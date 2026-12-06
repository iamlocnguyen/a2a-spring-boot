package dev.a2a.agent.runtime;

import dev.a2a.agent.llm.LlmMessage;
import dev.a2a.agent.memory.MemoryExtractionService;
import dev.a2a.agent.memory.MemoryRetriever;
import dev.a2a.agent.runtime.AgentRuntime.RunResult;
import dev.a2a.agent.runtime.AgentRuntime.Status;
import dev.a2a.agent.runtime.AgentRuntime.ToolTrace;
import dev.a2a.agent.store.Conversation;
import dev.a2a.agent.store.ConversationMessage;
import dev.a2a.agent.store.ConversationMessage.Role;
import dev.a2a.agent.store.ConversationMessageRepository;
import dev.a2a.agent.store.ConversationRepository;
import dev.a2a.agent.store.MemoryService;
import dev.a2a.agent.store.MemoryService.MemoryView;
import dev.a2a.agent.tool.Channel;
import dev.a2a.agent.tool.PeerInteraction;
import dev.a2a.agent.tool.PeerMatchContext;
import dev.a2a.agent.tool.RunState;
import dev.a2a.agent.tool.ToolContext;
import dev.a2a.common.BadRequestException;
import dev.a2a.common.NotFoundException;
import dev.a2a.common.TextNormalizer;
import java.time.Clock;
import java.time.Instant;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

/**
 * Coordinates conversation persistence, compact memory retrieval, AgentRuntime execution,
 * and isolated post-turn memory extraction.
 */
@Service
public class AgentService {

    static final int MAX_MESSAGE_LENGTH = 4000;
    private static final int MAX_HISTORY_TURNS = 20;

    private final AgentRuntime runtime;
    private final AgentProperties props;
    private final Clock clock;
    private final ConversationRepository conversations;
    private final ConversationMessageRepository messages;
    private final MemoryService memoryService;
    private final MemoryRetriever memoryRetriever;
    private final MemoryExtractionService extractionService;
    private final JsonMapper json;

    public AgentService(
            AgentRuntime runtime,
            AgentProperties props,
            Clock clock,
            ConversationRepository conversations,
            ConversationMessageRepository messages,
            MemoryService memoryService,
            JsonMapper json
    ) {
        this(runtime, props, clock, conversations, messages, memoryService, null, null, json);
    }

    @Autowired
    public AgentService(
            AgentRuntime runtime,
            AgentProperties props,
            Clock clock,
            ConversationRepository conversations,
            ConversationMessageRepository messages,
            MemoryService memoryService,
            MemoryRetriever memoryRetriever,
            MemoryExtractionService extractionService,
            JsonMapper json
    ) {
        this.runtime = runtime;
        this.props = props;
        this.clock = clock;
        this.conversations = conversations;
        this.messages = messages;
        this.memoryService = memoryService;
        this.memoryRetriever = memoryRetriever;
        this.extractionService = extractionService;
        this.json = json;
    }

    public record ChatResponse(
            UUID conversationId,
            String status,
            String reply,
            List<ToolTrace> traces,
            boolean tainted,
            List<PeerInteraction> peerInteractions
    ) {
        public ChatResponse(UUID conversationId, String status, String reply, List<ToolTrace> traces) {
            this(conversationId, status, reply, traces, false, List.of());
        }
    }

    public record ConversationMessageView(
            UUID id,
            String role,
            String content,
            List<ToolTrace> traces,
            Instant createdAt
    ) {}

    public record ConversationView(
            UUID id,
            String title,
            Channel channel,
            boolean tainted,
            Instant updatedAt,
            List<ConversationMessageView> messages
    ) {
        public ConversationView(
                UUID id,
                String title,
                Channel channel,
                Instant updatedAt,
                List<ConversationMessageView> messages
        ) {
            this(id, title, channel, false, updatedAt, messages);
        }
    }

    public ChatResponse chat(UUID conversationId, String rawMessage, Channel channel) {
        return chat(conversationId, rawMessage, channel, null);
    }

    public ChatResponse chat(UUID conversationId, String rawMessage, Channel channel, Set<UUID> allowedPeerIds) {
        String userMessage = normalizeMessage(rawMessage);
        Conversation conversation = resolveOrCreateConversation(conversationId, userMessage, channel);

        List<ConversationMessage> existing = messages.findByConversationIdOrderByCreatedAtAsc(conversation.getId());
        List<LlmMessage> history = toLlmHistory(existing);
        String memoryContext = "";
        PeerMatchContext peerMatchContext = PeerMatchContext.EMPTY;
        if (channel == Channel.LOCAL_UI) {
            if (props.includeMemoryContext()) {
                memoryContext = buildMemoryContext(userMessage);
            }
            peerMatchContext = buildPeerMatchContext(userMessage, memoryContext);
        }

        RunState runState = new RunState(
                clock.instant().plus(props.runTimeout()),
                props.maxPeerCalls(),
                conversation.isTainted(),
                allowedPeerIds,
                peerMatchContext
        );
        RunResult result = runtime.run(
                history,
                memoryContext,
                userMessage,
                new ToolContext(channel, conversation.getId(), runState)
        );
        persistTurn(conversation, userMessage, result, runState.isTainted());

        if (extractionService != null
                && channel == Channel.LOCAL_UI
                && result.status() == Status.COMPLETED
                && !runState.isTainted()
                && !conversation.isTainted()) {
            extractionService.extractAndStore(conversation.getId(), userMessage);
        }

        return new ChatResponse(
                conversation.getId(),
                result.status().name(),
                result.text(),
                result.traces(),
                runState.isTainted(),
                result.peerInteractions()
        );
    }

    @Transactional(readOnly = true)
    public ConversationView getConversation(UUID conversationId) {
        return getConversation(conversationId, null);
    }

    @Transactional(readOnly = true)
    public ConversationView getConversation(UUID conversationId, Channel requiredChannel) {
        if (conversationId == null) {
            throw new BadRequestException("Conversation ID is required.");
        }
        Conversation conversation = conversations.findById(conversationId)
                .orElseThrow(() -> new NotFoundException("Conversation not found: " + conversationId));
        if (requiredChannel != null && conversation.getChannel() != requiredChannel) {
            throw new NotFoundException("Conversation not found: " + conversationId);
        }
        List<ConversationMessageView> views = messages.findByConversationIdOrderByCreatedAtAsc(conversationId).stream()
                .map(this::toMessageView)
                .toList();
        return new ConversationView(
                conversation.getId(),
                conversation.getTitle(),
                conversation.getChannel(),
                conversation.isTainted(),
                conversation.getUpdatedAt(),
                views
        );
    }

    @Transactional
    protected Conversation resolveOrCreateConversation(UUID conversationId, String userMessage, Channel channel) {
        if (conversationId != null) {
            Conversation existing = conversations.findById(conversationId)
                    .orElseThrow(() -> new NotFoundException("Conversation not found: " + conversationId));
            if (channel == Channel.A2A && existing.getChannel() != Channel.A2A) {
                throw new NotFoundException("Conversation not found: " + conversationId);
            }
            return existing;
        }
        String title = userMessage.length() <= 80 ? userMessage : userMessage.substring(0, 77) + "...";
        return conversations.save(new Conversation(title, channel));
    }

    @Transactional
    protected void persistTurn(Conversation conversation, String userMessage, RunResult result, boolean tainted) {
        messages.save(new ConversationMessage(conversation.getId(), Role.USER, userMessage, null));
        String traceJson = result.traces().isEmpty() ? null : writeTraces(result.traces());
        messages.save(new ConversationMessage(conversation.getId(), Role.ASSISTANT, result.text(), traceJson));
        if (tainted) {
            conversation.markTainted();
        }
        conversation.touch();
        conversations.save(conversation);
    }

    private List<LlmMessage> toLlmHistory(List<ConversationMessage> existing) {
        int start = Math.max(0, existing.size() - MAX_HISTORY_TURNS);
        return existing.subList(start, existing.size()).stream()
                .map(msg -> msg.getRole() == Role.USER
                        ? (LlmMessage) new LlmMessage.User(msg.getContent())
                        : new LlmMessage.Assistant(msg.getContent()))
                .toList();
    }

    private PeerMatchContext buildPeerMatchContext(String userMessage, String memoryContext) {
        Set<String> userTokens = TextNormalizer.tokenizeCapped(userMessage, 40);
        Set<String> memoryTokens = memoryContext == null || memoryContext.isBlank()
                ? Set.of()
                : TextNormalizer.tokenizeCapped(memoryContext, 80);
        return new PeerMatchContext(userTokens, memoryTokens);
    }

    private String buildMemoryContext(String userMessage) {
        if (memoryRetriever != null) {
            return memoryRetriever.buildPromptContext(userMessage);
        }
        List<MemoryView> memories = memoryService.listRecent();
        if (memories.isEmpty()) {
            return "";
        }
        return memories.stream()
                .limit(15)
                .map(m -> "- [" + m.category() + "] " + m.content())
                .collect(Collectors.joining("\n"));
    }

    private String normalizeMessage(String raw) {
        if (raw == null || raw.trim().isEmpty()) {
            throw new BadRequestException("Message is required.");
        }
        String trimmed = raw.trim();
        if (trimmed.length() > MAX_MESSAGE_LENGTH) {
            throw new BadRequestException("Message must not exceed " + MAX_MESSAGE_LENGTH + " characters.");
        }
        return trimmed;
    }

    private String writeTraces(List<ToolTrace> traces) {
        try {
            return json.writeValueAsString(traces);
        } catch (JacksonException ex) {
            return null;
        }
    }

    private ConversationMessageView toMessageView(ConversationMessage msg) {
        List<ToolTrace> traces = List.of();
        if (msg.getToolTraceJson() != null && !msg.getToolTraceJson().isBlank()) {
            try {
                traces = json.readValue(
                        msg.getToolTraceJson(),
                        json.getTypeFactory().constructCollectionType(List.class, ToolTrace.class)
                );
            } catch (JacksonException ignored) {
                traces = List.of();
            }
        }
        return new ConversationMessageView(
                msg.getId(),
                msg.getRole().name(),
                msg.getContent(),
                traces,
                msg.getCreatedAt()
        );
    }
}
