package dev.a2a.agent.peer;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import jakarta.persistence.Version;
import java.time.Instant;
import java.util.UUID;

/**
 * Registered external A2A peer agent, storing encrypted optional credentials and cached Agent Card.
 */
@Entity
@Table(
        name = "peer_agent",
        uniqueConstraints = @UniqueConstraint(name = "uk_peer_agent_name", columnNames = "name"),
        indexes = @Index(name = "idx_peer_agent_status", columnList = "status")
)
public class PeerAgent {

    @Id
    private UUID id;

    @Version
    private Long version;

    @Column(nullable = false, length = 80)
    private String name;

    @Column(name = "base_url", nullable = false, length = 500)
    private String baseUrl;

    @Column(name = "token_ciphertext", length = 4096)
    private String tokenCiphertext;

    @Column(name = "card_json", columnDefinition = "text")
    private String cardJson;

    @Column(name = "rpc_url", length = 500)
    private String rpcUrl;

    @Column(name = "protocol_version", length = 10)
    private String protocolVersion;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private PeerStatus status = PeerStatus.NEVER_SYNCED;

    @Column(nullable = false)
    private boolean enabled = true;

    @Enumerated(EnumType.STRING)
    @Column(length = 32)
    private PeerCategory category = PeerCategory.GENERAL;

    @Column(name = "tags", length = 350)
    private String tagsCsv;

    @Column(name = "last_error_code", length = 40)
    private String lastErrorCode;

    @Column(name = "last_sync_attempt_at")
    private Instant lastSyncAttemptAt;

    @Column(name = "last_synced_at")
    private Instant lastSyncedAt;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected PeerAgent() {
    }

    public PeerAgent(UUID id, String name, String baseUrl, boolean enabled) {
        this.id = id;
        this.name = name;
        this.baseUrl = baseUrl;
        this.enabled = enabled;
        this.status = PeerStatus.NEVER_SYNCED;
    }

    @PrePersist
    void onCreate() {
        Instant now = Instant.now();
        this.createdAt = now;
        this.updatedAt = now;
    }

    @PreUpdate
    void onUpdate() {
        this.updatedAt = Instant.now();
    }

    public UUID getId() {
        return id;
    }

    public Long getVersion() {
        return version;
    }

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    public String getBaseUrl() {
        return baseUrl;
    }

    public void setBaseUrl(String baseUrl) {
        this.baseUrl = baseUrl;
    }

    public String getTokenCiphertext() {
        return tokenCiphertext;
    }

    public void setTokenCiphertext(String tokenCiphertext) {
        this.tokenCiphertext = tokenCiphertext;
    }

    public String getCardJson() {
        return cardJson;
    }

    public void setCardJson(String cardJson) {
        this.cardJson = cardJson;
    }

    public String getRpcUrl() {
        return rpcUrl;
    }

    public void setRpcUrl(String rpcUrl) {
        this.rpcUrl = rpcUrl;
    }

    public String getProtocolVersion() {
        return protocolVersion;
    }

    public void setProtocolVersion(String protocolVersion) {
        this.protocolVersion = protocolVersion;
    }

    public PeerStatus getStatus() {
        return status;
    }

    public void setStatus(PeerStatus status) {
        this.status = status;
    }

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public PeerCategory getCategory() {
        return category == null ? PeerCategory.GENERAL : category;
    }

    public void setCategory(PeerCategory category) {
        this.category = category == null ? PeerCategory.GENERAL : category;
    }

    public String getTagsCsv() {
        return tagsCsv;
    }

    public void setTagsCsv(String tagsCsv) {
        this.tagsCsv = tagsCsv;
    }

    public String getLastErrorCode() {
        return lastErrorCode;
    }

    public void setLastErrorCode(String lastErrorCode) {
        this.lastErrorCode = lastErrorCode;
    }

    public Instant getLastSyncAttemptAt() {
        return lastSyncAttemptAt;
    }

    public void setLastSyncAttemptAt(Instant lastSyncAttemptAt) {
        this.lastSyncAttemptAt = lastSyncAttemptAt;
    }

    public Instant getLastSyncedAt() {
        return lastSyncedAt;
    }

    public void setLastSyncedAt(Instant lastSyncedAt) {
        this.lastSyncedAt = lastSyncedAt;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }

    @Override
    public String toString() {
        return "PeerAgent{id=" + id + ", name='" + name + "', baseUrl='" + baseUrl + "', status=" + status + "}";
    }
}
