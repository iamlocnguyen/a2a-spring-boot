package dev.a2a.agent.store;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;

/**
 * Stores vector embeddings separately from AgentMemory so normal listing queries never load bytea blobs.
 */
@Entity
@Table(name = "memory_embeddings")
public class MemoryEmbedding {

    @Id
    @Column(name = "memory_id", nullable = false, updatable = false)
    private UUID memoryId;

    @Column(nullable = false, length = 80)
    private String model;

    @Column(nullable = false)
    private int dimensions;

    @Column(name = "content_hash", nullable = false, length = 64)
    private String contentHash;

    @Column(name = "vector_bytes", nullable = false)
    private byte[] vectorBytes;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected MemoryEmbedding() {
    }

    public MemoryEmbedding(UUID memoryId, String model, int dimensions, String contentHash, byte[] vectorBytes) {
        this.memoryId = memoryId;
        this.model = model;
        this.dimensions = dimensions;
        this.contentHash = contentHash;
        this.vectorBytes = vectorBytes == null ? new byte[0] : vectorBytes.clone();
    }

    @PrePersist
    @PreUpdate
    void touch() {
        this.updatedAt = Instant.now();
    }

    public UUID getMemoryId() {
        return memoryId;
    }

    public String getModel() {
        return model;
    }

    public int getDimensions() {
        return dimensions;
    }

    public String getContentHash() {
        return contentHash;
    }

    public byte[] getVectorBytes() {
        return vectorBytes == null ? new byte[0] : vectorBytes.clone();
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }

    public void updateVector(String model, int dimensions, String contentHash, byte[] vectorBytes) {
        this.model = model;
        this.dimensions = dimensions;
        this.contentHash = contentHash;
        this.vectorBytes = vectorBytes == null ? new byte[0] : vectorBytes.clone();
    }
}
