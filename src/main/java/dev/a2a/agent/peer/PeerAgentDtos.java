package dev.a2a.agent.peer;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Strict request and non-secret response DTOs for managing peer A2A agents.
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
            Boolean enabled
    ) {}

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
            Boolean enabled
    ) {}

    public record RefreshPeerRequest() {}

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
            List<PeerSkillView> skills
    ) {}
}
