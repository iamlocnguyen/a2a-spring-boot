package dev.a2a.dto;

import dev.a2a.entity.PeerAgent;
import dev.a2a.entity.PeerProtocolVersion;
import dev.a2a.entity.PeerStatus;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Public API response view of a registered {@link PeerAgent}.
 *
 * <p>Never exposes the stored bearer token — only {@code hasAuthToken}.
 */
public record PeerAgentResponse(
        UUID id,
        String name,
        String description,
        String baseUrl,
        String rpcUrl,
        PeerProtocolVersion protocolVersion,
        PeerProtocolVersion detectedProtocol,
        boolean hasAuthToken,
        List<PeerSkillDto> skills,
        Instant cardFetchedAt,
        PeerStatus lastStatus,
        String lastError,
        boolean enabled,
        Instant createdAt,
        Instant updatedAt) {

    /**
     * Maps a {@link PeerAgent} entity and its parsed skills into an immutable API response DTO.
     */
    public static PeerAgentResponse from(PeerAgent peer, List<PeerSkillDto> skills) {
        return new PeerAgentResponse(
                peer.getId(),
                peer.getName(),
                peer.getDescription(),
                peer.getBaseUrl(),
                peer.getRpcUrl(),
                peer.getProtocolVersion(),
                peer.getDetectedProtocol(),
                peer.hasAuthToken(),
                skills == null ? List.of() : List.copyOf(skills),
                peer.getCardFetchedAt(),
                peer.getLastStatus(),
                peer.getLastError(),
                peer.isEnabled(),
                peer.getCreatedAt(),
                peer.getUpdatedAt());
    }
}
