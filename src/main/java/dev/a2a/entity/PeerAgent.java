package dev.a2a.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.time.Instant;
import java.util.UUID;

/**
 * Persistent registry entry representing an external A2A peer agent.
 *
 * <p>Bearer tokens are stored only in encrypted form ({@code authTokenEnc}) and are intentionally
 * omitted from {@link #toString()} to prevent accidental secret leakage in logs.
 */
@Entity
@Table(
        name = "peer_agents",
        indexes = {
            @Index(name = "idx_peer_agents_updated_at", columnList = "updated_at"),
            @Index(name = "idx_peer_agents_enabled", columnList = "enabled")
        })
public class PeerAgent {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "name", nullable = false, length = 120)
    private String name;

    @Column(name = "description", length = 1000)
    private String description;

    @Column(name = "base_url", nullable = false, unique = true, length = 2048)
    private String baseUrl;

    @Column(name = "rpc_url", length = 2048)
    private String rpcUrl;

    @Enumerated(EnumType.STRING)
    @Column(name = "protocol_version", nullable = false, length = 16)
    private PeerProtocolVersion protocolVersion;

    @Enumerated(EnumType.STRING)
    @Column(name = "detected_protocol", length = 16)
    private PeerProtocolVersion detectedProtocol;

    @Column(name = "auth_token_enc", length = 2048)
    private String authTokenEnc;

    @Column(name = "skills_json", columnDefinition = "TEXT")
    private String skillsJson;

    @Column(name = "card_fetched_at")
    private Instant cardFetchedAt;

    @Enumerated(EnumType.STRING)
    @Column(name = "last_status", nullable = false, length = 16)
    private PeerStatus lastStatus;

    @Column(name = "last_error", length = 120)
    private String lastError;

    @Column(name = "enabled", nullable = false)
    private boolean enabled;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Version
    @Column(name = "version", nullable = false)
    private long version;

    protected PeerAgent() {}

    /**
     * Creates a new peer agent entry in {@link PeerStatus#NEW} state.
     *
     * @param name            Display name (fallback before discovery).
     * @param baseUrl         Normalized base URL (unique).
     * @param protocolVersion Configured protocol preference (defaults to {@link PeerProtocolVersion#AUTO}).
     * @param authTokenEnc    Optional encrypted bearer token ciphertext.
     * @param enabled         Whether the peer is enabled for outbound calls and LLM tools.
     * @param now             Creation timestamp.
     */
    public PeerAgent(
            String name,
            String baseUrl,
            PeerProtocolVersion protocolVersion,
            String authTokenEnc,
            boolean enabled,
            Instant now) {
        this.name = name;
        this.baseUrl = baseUrl;
        this.protocolVersion = protocolVersion == null ? PeerProtocolVersion.AUTO : protocolVersion;
        this.authTokenEnc = authTokenEnc;
        this.lastStatus = PeerStatus.NEW;
        this.enabled = enabled;
        this.createdAt = now;
        this.updatedAt = now;
    }

    public UUID getId() {
        return id;
    }

    public String getName() {
        return name;
    }

    public String getDescription() {
        return description;
    }

    public String getBaseUrl() {
        return baseUrl;
    }

    public String getRpcUrl() {
        return rpcUrl;
    }

    public PeerProtocolVersion getProtocolVersion() {
        return protocolVersion;
    }

    public PeerProtocolVersion getDetectedProtocol() {
        return detectedProtocol;
    }

    public String getAuthTokenEnc() {
        return authTokenEnc;
    }

    public boolean hasAuthToken() {
        return authTokenEnc != null && !authTokenEnc.isBlank();
    }

    public String getSkillsJson() {
        return skillsJson;
    }

    public Instant getCardFetchedAt() {
        return cardFetchedAt;
    }

    public PeerStatus getLastStatus() {
        return lastStatus;
    }

    public String getLastError() {
        return lastError;
    }

    public boolean isEnabled() {
        return enabled;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }

    public long getVersion() {
        return version;
    }

    public void updateName(String name, Instant now) {
        this.name = name;
        this.updatedAt = now;
    }

    public void updateBaseUrl(String baseUrl, Instant now) {
        this.baseUrl = baseUrl;
        // Reset cached discovery metadata when base URL changes so stale endpoints are never called.
        this.rpcUrl = null;
        this.detectedProtocol = null;
        this.cardFetchedAt = null;
        this.lastStatus = PeerStatus.NEW;
        this.lastError = null;
        this.updatedAt = now;
    }

    public void updateProtocolVersion(PeerProtocolVersion protocolVersion, Instant now) {
        this.protocolVersion = protocolVersion;
        this.updatedAt = now;
    }

    public void updateAuthTokenEnc(String authTokenEnc, Instant now) {
        this.authTokenEnc = authTokenEnc;
        this.updatedAt = now;
    }

    public void updateEnabled(boolean enabled, Instant now) {
        this.enabled = enabled;
        this.updatedAt = now;
    }

    /**
     * Records a successful Agent Card discovery snapshot on this peer.
     */
    public void recordDiscoverySuccess(
            String discoveredName,
            String discoveredDescription,
            String discoveredRpcUrl,
            PeerProtocolVersion detectedProtocol,
            String skillsJson,
            Instant now) {
        if (discoveredName != null && !discoveredName.isBlank()) {
            this.name = discoveredName;
        }
        this.description = discoveredDescription;
        this.rpcUrl = discoveredRpcUrl;
        this.detectedProtocol = detectedProtocol;
        this.skillsJson = skillsJson;
        this.cardFetchedAt = now;
        this.lastStatus = PeerStatus.READY;
        this.lastError = null;
        this.updatedAt = now;
    }

    /**
     * Marks the peer as healthy after a successful outbound call.
     */
    public void recordCallSuccess(Instant now) {
        this.lastStatus = PeerStatus.READY;
        this.lastError = null;
        this.updatedAt = now;
    }

    /**
     * Records a safe, short error code after a failed discovery or outbound call.
     */
    public void recordError(String safeErrorCode, Instant now) {
        this.lastStatus = PeerStatus.ERROR;
        this.lastError = safeErrorCode;
        this.updatedAt = now;
    }

    /**
     * Resolves the effective protocol dialect for outbound calls, preferring explicit configuration
     * over card-detected protocol, and defaulting to {@link PeerProtocolVersion#V0_3}.
     */
    public PeerProtocolVersion resolveEffectiveProtocol() {
        if (protocolVersion != null && protocolVersion != PeerProtocolVersion.AUTO) {
            return protocolVersion;
        }
        return detectedProtocol != null && detectedProtocol != PeerProtocolVersion.AUTO
                ? detectedProtocol
                : PeerProtocolVersion.V0_3;
    }

    @Override
    public String toString() {
        return "PeerAgent{id=" + id + ", name='" + name + "', baseUrl='" + baseUrl + "', enabled=" + enabled + "}";
    }
}
