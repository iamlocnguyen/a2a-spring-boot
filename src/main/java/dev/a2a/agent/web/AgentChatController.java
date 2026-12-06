package dev.a2a.agent.web;

import dev.a2a.agent.runtime.AgentService;
import dev.a2a.agent.runtime.AgentService.ChatResponse;
import dev.a2a.agent.runtime.AgentService.ConversationView;
import dev.a2a.agent.store.Conversation;
import dev.a2a.agent.store.ConversationRepository;
import dev.a2a.agent.tool.Channel;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Local UI REST endpoints for chatting with the Personal Agent.
 */
@RestController
@RequestMapping("/api/agent")
public class AgentChatController {

    public record ChatRequest(
            UUID conversationId,
            @NotBlank(message = "Message is required.")
            @Size(max = 4000, message = "Message must not exceed 4000 characters.")
            String message,
            List<UUID> allowedPeerIds
    ) {
        public ChatRequest(UUID conversationId, String message) {
            this(conversationId, message, null);
        }
    }

    public record ConversationSummary(UUID id, String title, Channel channel, boolean tainted, Instant updatedAt) {
        public ConversationSummary(UUID id, String title, Channel channel, Instant updatedAt) {
            this(id, title, channel, false, updatedAt);
        }

        static ConversationSummary from(Conversation c) {
            return new ConversationSummary(c.getId(), c.getTitle(), c.getChannel(), c.isTainted(), c.getUpdatedAt());
        }
    }

    private final AgentService agentService;
    private final ConversationRepository conversations;

    public AgentChatController(AgentService agentService, ConversationRepository conversations) {
        this.agentService = agentService;
        this.conversations = conversations;
    }

    @PostMapping("/chat")
    public ChatResponse chat(@Valid @RequestBody ChatRequest request) {
        if (request.allowedPeerIds() == null) {
            return agentService.chat(request.conversationId(), request.message(), Channel.LOCAL_UI);
        }
        return agentService.chat(
                request.conversationId(),
                request.message(),
                Channel.LOCAL_UI,
                new HashSet<>(request.allowedPeerIds())
        );
    }

    @GetMapping("/conversations")
    public List<ConversationSummary> listConversations() {
        return conversations.findTop20ByOrderByUpdatedAtDesc().stream()
                .map(ConversationSummary::from)
                .toList();
    }

    @GetMapping("/conversations/{id}")
    public ConversationView getConversation(@PathVariable UUID id) {
        return agentService.getConversation(id);
    }
}
