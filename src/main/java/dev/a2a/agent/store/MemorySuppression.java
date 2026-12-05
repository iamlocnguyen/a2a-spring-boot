package dev.a2a.agent.store;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;
import java.time.Instant;

/**
 * Records normalized content hashes of deleted memories so auto-extraction does not re-learn them.
 */
@Entity
@Table(name = "memory_suppressions")
public class MemorySuppression {

    @Id
    @Column(name = "content_hash", nullable = false, length = 64)
    private String contentHash;

    @Column(name = "subject_key", length = 128)
    private String subjectKey;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected MemorySuppression() {
    }

    public MemorySuppression(String contentHash, String subjectKey) {
        this.contentHash = contentHash;
        this.subjectKey = subjectKey;
    }

    @PrePersist
    void onCreate() {
        this.createdAt = Instant.now();
    }

    public String getContentHash() {
        return contentHash;
    }

    public String getSubjectKey() {
        return subjectKey;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}
