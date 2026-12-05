package dev.a2a.agent.training;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

/**
 * Explicit opt-in approval record for exporting a conversation to Vertex AI SFT JSONL.
 * Tracks contentHash so post-approval mutations invalidate export eligibility.
 */
@Entity
@Table(name = "training_curations")
public class TrainingCuration {

    @Id
    @Column(name = "conversation_id", nullable = false, updatable = false)
    private UUID conversationId;

    @Column(name = "content_hash", nullable = false, length = 64)
    private String contentHash;

    @Column(name = "approved_at", nullable = false, updatable = false)
    private Instant approvedAt;

    protected TrainingCuration() {
    }

    public TrainingCuration(UUID conversationId, String contentHash) {
        this.conversationId = conversationId;
        this.contentHash = contentHash;
    }

    @PrePersist
    void onCreate() {
        if (this.approvedAt == null) {
            this.approvedAt = Instant.now();
        }
    }

    public UUID getConversationId() {
        return conversationId;
    }

    public String getContentHash() {
        return contentHash;
    }

    public Instant getApprovedAt() {
        return approvedAt;
    }

    public void updateApproval(String contentHash, Instant approvedAt) {
        this.contentHash = contentHash;
        this.approvedAt = approvedAt;
    }
}
