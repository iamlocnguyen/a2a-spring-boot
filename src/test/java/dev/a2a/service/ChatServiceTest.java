package dev.a2a.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import dev.a2a.dto.ChatSessionResponse;
import dev.a2a.dto.CreateChatSessionRequest;
import dev.a2a.dto.SendMessageResponse;
import dev.a2a.entity.ChatMessage;
import dev.a2a.entity.ChatRole;
import dev.a2a.entity.ChatSession;
import dev.a2a.exception.ApiException;
import dev.a2a.repository.ChatMessageRepository;
import dev.a2a.repository.ChatSessionRepository;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;

@ExtendWith(MockitoExtension.class)
class ChatServiceTest {

    private static final Instant FIXED_NOW = Instant.parse("2026-12-07T05:00:00Z");

    @Mock
    private ChatSessionRepository sessionRepository;

    @Mock
    private ChatMessageRepository messageRepository;

    @Mock
    private ChatReplyGenerator replyGenerator;

    private ChatService chatService;

    @BeforeEach
    void setUp() {
        PlatformTransactionManager txManager = new PlatformTransactionManager() {
            @Override
            public TransactionStatus getTransaction(TransactionDefinition definition) {
                return new SimpleTransactionStatus();
            }

            @Override
            public void commit(TransactionStatus status) {}

            @Override
            public void rollback(TransactionStatus status) {}
        };
        TransactionTemplate tx = new TransactionTemplate(txManager);
        chatService = new ChatService(
                tx,
                sessionRepository,
                messageRepository,
                replyGenerator);
    }

    @Test
    void createSessionDefaultsBlankTitleToNewChat() {
        when(sessionRepository.saveAndFlush(any(ChatSession.class)))
                .thenAnswer(inv -> inv.getArgument(0));

        Instant before = Instant.now().truncatedTo(ChronoUnit.MICROS);
        ChatSessionResponse res = chatService.createSession(new CreateChatSessionRequest("   "));
        Instant after = Instant.now().truncatedTo(ChronoUnit.MICROS);

        assertThat(res.title()).isEqualTo("New Chat");
        assertThat(res.createdAt()).isNotNull().isBetween(before, after);
    }

    @Test
    void buildAutoTitleCollapsesWhitespaceAndTruncatesByCodePoints() {
        assertThat(ChatService.buildAutoTitle("  Xin   chào\n\tthế giới  "))
                .isEqualTo("Xin chào thế giới");

        String emojiHeavy = "😀".repeat(65);
        String truncated = ChatService.buildAutoTitle(emojiHeavy);
        assertThat(truncated).endsWith("…");
        assertThat(truncated.codePointCount(0, truncated.length())).isEqualTo(61);
    }

    @Test
    void listSessionsRejectsInvalidLimit() {
        assertThatThrownBy(() -> chatService.listSessions(0))
                .isInstanceOf(ApiException.class)
                .extracting("status")
                .isEqualTo(HttpStatus.BAD_REQUEST);

        assertThatThrownBy(() -> chatService.listSessions(101))
                .isInstanceOf(ApiException.class)
                .extracting("status")
                .isEqualTo(HttpStatus.BAD_REQUEST);
    }

    @Test
    void sendMessageThrows502WhenReplyGeneratorFailsWithoutLeakingReason() {
        UUID sessionId = UUID.randomUUID();
        ChatSession session = new ChatSession(null, FIXED_NOW);
        when(sessionRepository.findByIdForUpdate(sessionId)).thenReturn(Optional.of(session));
        when(sessionRepository.saveAndFlush(any(ChatSession.class))).thenAnswer(inv -> inv.getArgument(0));
        when(messageRepository.saveAndFlush(any(ChatMessage.class))).thenAnswer(inv -> inv.getArgument(0));
        when(messageRepository.findBySessionIdOrdered(any(), any()))
                .thenReturn(List.of(new ChatMessage(session, ChatRole.USER, "Hello", FIXED_NOW)));
        when(replyGenerator.generateReply(any())).thenThrow(new RuntimeException("secret-upstream-key"));

        assertThatThrownBy(() -> chatService.sendMessage(sessionId, "Hello"))
                .isInstanceOf(ApiException.class)
                .hasMessage("Failed to generate assistant reply.")
                .extracting("status")
                .isEqualTo(HttpStatus.BAD_GATEWAY);
    }

    @Test
    void sendMessagePersistsUserAndAssistantAndAutoTitlesUntitledSession() {
        UUID sessionId = UUID.randomUUID();
        ChatSession session = new ChatSession(null, FIXED_NOW);
        when(sessionRepository.findByIdForUpdate(sessionId)).thenReturn(Optional.of(session));
        when(sessionRepository.saveAndFlush(any(ChatSession.class))).thenAnswer(inv -> inv.getArgument(0));
        when(messageRepository.saveAndFlush(any(ChatMessage.class))).thenAnswer(inv -> inv.getArgument(0));
        when(messageRepository.findBySessionIdOrdered(any(), any()))
                .thenReturn(List.of(new ChatMessage(session, ChatRole.USER, "Xin chào", FIXED_NOW)));
        when(replyGenerator.generateReply(any())).thenReturn("Chào bạn!");

        SendMessageResponse res = chatService.sendMessage(sessionId, "  Xin chào  ");

        assertThat(res.session().title()).isEqualTo("Xin chào");
        assertThat(res.userMessage().role()).isEqualTo(ChatRole.USER);
        assertThat(res.userMessage().content()).isEqualTo("Xin chào");
        assertThat(res.assistantMessage().role()).isEqualTo(ChatRole.ASSISTANT);
        assertThat(res.assistantMessage().content()).isEqualTo("Chào bạn!");
    }

    @Test
    void deleteSessionBulkDeletesMessagesThenSession() {
        UUID sessionId = UUID.randomUUID();
        ChatSession session = new ChatSession("Test", FIXED_NOW);
        when(sessionRepository.findByIdForUpdate(sessionId)).thenReturn(Optional.of(session));

        chatService.deleteSession(sessionId);

        verify(messageRepository).deleteAllBySessionId(sessionId);
        verify(sessionRepository).delete(session);
    }
}
