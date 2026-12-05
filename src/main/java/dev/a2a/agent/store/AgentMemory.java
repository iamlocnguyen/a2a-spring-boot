package dev.a2a.agent.store;

import dev.a2a.agent.memory.VectorCodec;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.time.Instant;
import java.util.UUID;
import org.hibernate.annotations.ColumnDefault;

/**
 * Persistent personal memory item remembered by the agent across conversations.
 */
@Entity
@Table(
        name = "agent_memories",
        indexes = {
                @Index(name = "idx_agent_memories_updated", columnList = "updated_at"),
                @Index(name = "uk_agent_memories_subject_key", columnList = "subject_key", unique = true),
                @Index(name = "idx_agent_memories_content_hash", columnList = "content_hash")
        }
)
public class AgentMemory {

    public static final String SOURCE_MANUAL = "MANUAL";
    public static final String SOURCE_AUTO = "AUTO";

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(nullable = false, length = 64)
    private String category;

    @Column(nullable = false, length = 2000)
    private String content;

    @Column(length = 16)
    private String source;

    @Column(name = "subject_key", length = 128)
    private String subjectKey;

    @Column(name = "content_hash", length = 64)
    private String contentHash;

    @Version
    @ColumnDefault("0")
    @Column(nullable = false)
    private long version = 0L;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected AgentMemory() {
    }

    public AgentMemory(String category, String content) {
        this(category, content, SOURCE_MANUAL, null, VectorCodec.sha256Hex(content));
    }

    public AgentMemory(String category, String content, String source, String subjectKey, String contentHash) {
        this.category = category;
        this.content = content;
        this.source = source;
        this.subjectKey = subjectKey;
        this.contentHash = contentHash != null ? contentHash : VectorCodec.sha256Hex(content);
    }

    @PrePersist
    void onCreate() {
        Instant now = Instant.now();
        this.createdAt = now;
        this.updatedAt = now;
        if (this.contentHash == null && this.content != null) {
            this.contentHash = VectorCodec.sha256Hex(this.content);
        }
    }

    @PreUpdate
    void onUpdate() {
        this.updatedAt = Instant.now();
        if (this.content != null) {
            this.contentHash = VectorCodec.sha256Hex(this.content);
        }
    }

    public UUID getId() {
        return id;
    }

    public String getCategory() {
        return category;
    }

    public String getContent() {
        return content;
    }

    public String getSource() {
        return source == null || source.isBlank() ? SOURCE_MANUAL : source;
    }

    public boolean isManual() {
        return SOURCE_MANUAL.equalsIgnoreCase(getSource());
    }

    public String getSubjectKey() {
        return subjectKey;
    }

    public String getContentHash() {
        return contentHash;
    }

    public long getVersion() {
        return version;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }

    public void updateAutoFact(String category, String content, String contentHash) {
        this.category = category;
        this.content = content;
        this.contentHash = contentHash;
        this.source = SOURCE_AUTO;
    }
}
