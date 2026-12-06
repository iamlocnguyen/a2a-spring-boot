package dev.a2a.agent.peer;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Strict request and non-secret response DTOs for managing and querying peer A2A agents.
 */
public final class PeerAgentDtos {

    private PeerAgentDtos() {
    }

    public record CreatePeerRequest(
            @NotBlank(message = "Peer name is required.")
            @Size(max = 80, message = "Peer name must not exceed 80 characters.")
            String name,
            @NotBlank(message = "Base URL is required.")
            @Size(max = 500, message = "Base URL must not exceed 500 characters.")
            String baseUrl,
            @Size(max = 1024, message = "Bearer token must not exceed 1024 characters.")
            String bearerToken,
            Boolean enabled,
            @Size(max = 32, message = "Category must not exceed 32 characters.")
            String category,
            @Size(max = 10, message = "At most 10 tags are allowed.")
            List<String> tags
    ) {
        public CreatePeerRequest(String name, String baseUrl, String bearerToken, Boolean enabled) {
            this(name, baseUrl, bearerToken, enabled, null, null);
        }
    }

    public record UpdatePeerRequest(
            @NotNull(message = "Version is required.")
            @PositiveOrZero(message = "Version must be zero or positive.")
            Long version,
            @NotBlank(message = "Peer name is required.")
            @Size(max = 80, message = "Peer name must not exceed 80 characters.")
            String name,
            @NotBlank(message = "Base URL is required.")
            @Size(max = 500, message = "Base URL must not exceed 500 characters.")
            String baseUrl,
            @Size(max = 1024, message = "Bearer token must not exceed 1024 characters.")
            String bearerToken,
            Boolean clearToken,
            Boolean enabled,
            @Size(max = 32, message = "Category must not exceed 32 characters.")
            String category,
            @Size(max = 10, message = "At most 10 tags are allowed.")
            List<String> tags
    ) {
        public UpdatePeerRequest(
                Long version,
                String name,
                String baseUrl,
                String bearerToken,
                Boolean clearToken,
                Boolean enabled
        ) {
            this(version, name, baseUrl, bearerToken, clearToken, enabled, null, null);
        }
    }

    public record RefreshPeerRequest() {}

    public record AskPeerRequest(
            @NotBlank(message = "Message is required.")
            @Size(max = 4000, message = "Message must not exceed 4000 characters.")
            String message,
            @Pattern(regexp = "^[A-Za-z0-9._:-]{1,128}$", message = "Invalid contextId format.")
            String contextId
    ) {}

    public record AskPeerResponse(
            UUID peerId,
            String text,
            String contextId,
            String state,
            String protocolVersion,
            boolean truncated,
            boolean untrusted
    ) {}

    public record PeerSkillView(
            String id,
            String name,
            String description,
            List<String> tags
    ) {}

    public record PeerAgentView(
            UUID id,
            Long version,
            String name,
            String baseUrl,
            String rpcUrl,
            String protocolVersion,
            PeerStatus status,
            boolean enabled,
            boolean hasToken,
            String lastErrorCode,
            Instant lastSyncAttemptAt,
            Instant lastSyncedAt,
            String cardName,
            String cardDescription,
            List<PeerSkillView> skills,
            String category,
            List<String> tags
    ) {
        public PeerAgentView(
                UUID id,
                Long version,
                String name,
                String baseUrl,
                String rpcUrl,
                String protocolVersion,
                PeerStatus status,
                boolean enabled,
                boolean hasToken,
                String lastErrorCode,
                Instant lastSyncAttemptAt,
                Instant lastSyncedAt,
                String cardName,
                String cardDescription,
                List<PeerSkillView> skills
        ) {
            this(
                    id, version, name, baseUrl, rpcUrl, protocolVersion, status, enabled,
                    hasToken, lastErrorCode, lastSyncAttemptAt, lastSyncedAt,
                    cardName, cardDescription, skills, PeerCategory.GENERAL.slug(), List.of()
            );
        }
    }
}
