package dev.a2a.service;

import dev.a2a.dto.ChatMessageResponse;
import dev.a2a.dto.ChatSessionResponse;
import dev.a2a.dto.ChatTurn;
import dev.a2a.dto.CreateChatSessionRequest;
import dev.a2a.dto.SendMessageResponse;
import dev.a2a.entity.ChatMessage;
import dev.a2a.entity.ChatRole;
import dev.a2a.entity.ChatSession;
import dev.a2a.exception.ApiException;
import dev.a2a.exception.ChatProviderException;
import dev.a2a.repository.ChatMessageRepository;
import dev.a2a.repository.ChatSessionRepository;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class ChatService {

    private static final Logger log = LoggerFactory.getLogger(ChatService.class);
    private static final int MAX_SESSIONS_LIMIT = 100;
    private static final int MAX_MESSAGES_LIMIT = 500;
    private static final int CONTEXT_HISTORY_LIMIT = 50;
    private static final int MAX_AUTO_TITLE_CODE_POINTS = 60;
    private static final int MAX_REPLY_CHARS = 16_000;

    private final TransactionTemplate tx;
    private final ChatSessionRepository sessionRepository;
    private final ChatMessageRepository messageRepository;
    private final ChatReplyGenerator replyGenerator;

    public ChatService(
            TransactionTemplate tx,
            ChatSessionRepository sessionRepository,
            ChatMessageRepository messageRepository,
            ChatReplyGenerator replyGenerator) {
        this.tx = tx;
        this.sessionRepository = sessionRepository;
        this.messageRepository = messageRepository;
        this.replyGenerator = replyGenerator;
    }

    public List<ChatSessionResponse> listSessions(int limit) {
        int safeLimit = validateLimit(limit, MAX_SESSIONS_LIMIT);
        return tx.execute(status -> sessionRepository
                .findAllByOrderByUpdatedAtDescIdDesc(PageRequest.of(0, safeLimit))
                .stream()
                .map(ChatSessionResponse::from)
                .toList());
    }

    public ChatSessionResponse createSession(CreateChatSessionRequest request) {
        String normalizedTitle = normalizeOptionalTitle(request == null ? null : request.title());
        return tx.execute(status -> {
            ChatSession saved = sessionRepository.saveAndFlush(new ChatSession(normalizedTitle, now()));
            return ChatSessionResponse.from(saved);
        });
    }

    public List<ChatMessageResponse> listMessages(UUID sessionId, int limit) {
        int safeLimit = validateLimit(limit, MAX_MESSAGES_LIMIT);
        return tx.execute(status -> {
            if (!sessionRepository.existsById(sessionId)) {
                throw ApiException.notFound("Chat session not found.");
            }
            return messageRepository.findBySessionIdOrdered(sessionId, PageRequest.of(0, safeLimit))
                    .stream()
                    .map(m -> ChatMessageResponse.from(m, sessionId))
                    .toList();
        });
    }

    public SendMessageResponse sendMessage(UUID sessionId, String rawContent) {
        String content = rawContent.strip();

        // Phase 1 (Tx1): lock session, persist USER message, auto-title if untitled, snapshot history
        Phase1Snapshot phase1 = tx.execute(status -> {
            ChatSession session = sessionRepository.findByIdForUpdate(sessionId)
                    .orElseThrow(() -> ApiException.notFound("Chat session not found."));
            Instant now = now();
            ChatMessage userMsg = messageRepository.saveAndFlush(
                    new ChatMessage(session, ChatRole.USER, content, now));
            session.renameIfUntitled(buildAutoTitle(content), now);
            session.touch(now);
            sessionRepository.saveAndFlush(session);

            List<ChatTurn> history = messageRepository
                    .findBySessionIdOrdered(sessionId, PageRequest.of(0, CONTEXT_HISTORY_LIMIT))
                    .stream()
                    .map(ChatTurn::from)
                    .toList();
            return new Phase1Snapshot(ChatMessageResponse.from(userMsg, sessionId), history);
        });

        // Phase 2 (outside Tx): generate reply without holding DB connection or row lock
        String replyContent = generateSafeReply(phase1.history());

        // Phase 3 (Tx2): lock session again, persist ASSISTANT message, touch updatedAt
        return tx.execute(status -> {
            ChatSession session = sessionRepository.findByIdForUpdate(sessionId)
                    .orElseThrow(() -> ApiException.notFound("Chat session was deleted."));
            Instant now = now();
            ChatMessage assistantMsg = messageRepository.saveAndFlush(
                    new ChatMessage(session, ChatRole.ASSISTANT, replyContent, now));
            session.touch(now);
            sessionRepository.saveAndFlush(session);

            return new SendMessageResponse(
                    ChatSessionResponse.from(session),
                    phase1.userMessage(),
                    ChatMessageResponse.from(assistantMsg, sessionId));
        });
    }

    public void deleteSession(UUID sessionId) {
        tx.executeWithoutResult(status -> {
            ChatSession session = sessionRepository.findByIdForUpdate(sessionId)
                    .orElseThrow(() -> ApiException.notFound("Chat session not found."));
            messageRepository.deleteAllBySessionId(sessionId);
            sessionRepository.delete(session);
        });
    }

    private String generateSafeReply(List<ChatTurn> history) {
        String rawReply;
        try {
            rawReply = replyGenerator.generateReply(history);
        } catch (ChatProviderException ex) {
            throw mapProviderException(ex);
        } catch (RuntimeException ex) {
            log.error("Reply generator failed", ex);
            throw ApiException.badGateway("Failed to generate assistant reply.");
        }
        if (rawReply == null || rawReply.isBlank()) {
            throw ApiException.badGateway("Assistant returned an empty reply.");
        }
        String sanitized = rawReply.replace("\u0000", "").strip();
        if (sanitized.length() > MAX_REPLY_CHARS) {
            return sanitized.substring(0, MAX_REPLY_CHARS);
        }
        return sanitized;
    }

    /**
     * Maps provider-neutral {@link ChatProviderException} categories to safe RFC 9457 HTTP errors
     * without ever leaking upstream SDK messages or credentials to the client.
     */
    private ApiException mapProviderException(ChatProviderException ex) {
        return switch (ex.getKind()) {
            case RATE_LIMITED -> {
                log.warn("LLM provider rate limited request", ex);
                yield ApiException.serviceUnavailable("AI service is temporarily busy. Please retry.");
            }
            case TIMEOUT -> {
                log.warn("LLM provider timed out", ex);
                yield ApiException.gatewayTimeout("AI service timed out. Please retry.");
            }
            case AUTH -> {
                log.error("LLM provider authentication/permission error — check GEMINI_API_KEY", ex);
                yield ApiException.badGateway("Failed to generate assistant reply.");
            }
            case EMPTY_RESPONSE -> {
                log.warn("LLM provider returned an empty response");
                yield ApiException.badGateway("Assistant returned an empty reply.");
            }
            case UPSTREAM -> {
                log.warn("LLM provider upstream failure", ex);
                yield ApiException.badGateway("Failed to generate assistant reply.");
            }
        };
    }

    private Instant now() {
        return Instant.now().truncatedTo(ChronoUnit.MICROS);
    }

    private static int validateLimit(int limit, int max) {
        if (limit < 1 || limit > max) {
            throw ApiException.badRequest("Parameter 'limit' must be between 1 and " + max + ".");
        }
        return limit;
    }

    private static String normalizeOptionalTitle(String rawTitle) {
        if (rawTitle == null) {
            return null;
        }
        String trimmed = rawTitle.strip();
        return trimmed.isEmpty() ? null : trimmed;
    }

    static String buildAutoTitle(String content) {
        String collapsed = content.replaceAll("\\s+", " ").strip();
        int count = collapsed.codePointCount(0, collapsed.length());
        if (count <= MAX_AUTO_TITLE_CODE_POINTS) {
            return collapsed;
        }
        int endIndex = collapsed.offsetByCodePoints(0, MAX_AUTO_TITLE_CODE_POINTS);
        return collapsed.substring(0, endIndex) + "…";
    }

    private record Phase1Snapshot(ChatMessageResponse userMessage, List<ChatTurn> history) {}
}
