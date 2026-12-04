package dev.a2a.agent.store;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

/**
 * Persistent message turn inside a conversation.
 */
@Entity
@Table(
        name = "conversation_messages",
        indexes = @Index(name = "idx_conversation_messages_conv_created", columnList = "conversation_id, created_at")
)
public class ConversationMessage {

    public enum Role {
        USER,
        ASSISTANT
    }

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "conversation_id", nullable = false)
    private UUID conversationId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 24)
    private Role role;

    @Column(nullable = false, columnDefinition = "TEXT")
    private String content;

    @Column(name = "tool_trace_json", columnDefinition = "TEXT")
    private String toolTraceJson;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected ConversationMessage() {
    }

    public ConversationMessage(UUID conversationId, Role role, String content, String toolTraceJson) {
        this.conversationId = conversationId;
        this.role = role;
        this.content = content;
        this.toolTraceJson = toolTraceJson;
    }

    @PrePersist
    void onCreate() {
        this.createdAt = Instant.now();
    }

    public UUID getId() {
        return id;
    }

    public UUID getConversationId() {
        return conversationId;
    }

    public Role getRole() {
        return role;
    }

    public String getContent() {
        return content;
    }

    public String getToolTraceJson() {
        return toolTraceJson;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}
