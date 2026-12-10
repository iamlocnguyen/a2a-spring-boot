package dev.a2a.dto;

import dev.a2a.entity.PeerProtocolVersion;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * Request body for registering a new external A2A peer agent ({@code POST /api/peers}).
 *
 * @param baseUrl         Base URL of the peer agent (required).
 * @param name            Optional display name; defaults to host name until discovery updates it.
 * @param protocolVersion Optional wire protocol preference ({@code AUTO}, {@code V0_3}, or {@code V1_0}).
 * @param authToken       Optional write-only Bearer token encrypted at rest (requires {@code A2A_PEER_TOKEN_KEY}).
 * @param enabled         Optional enabled flag (defaults to {@code true}).
 */
public record CreatePeerRequest(
        @NotBlank(message = "baseUrl must not be blank")
        @Size(max = 2048, message = "baseUrl must not exceed 2048 characters")
        String baseUrl,
        @Size(max = 120, message = "name must not exceed 120 characters") String name,
        PeerProtocolVersion protocolVersion,
        @Size(max = 1024, message = "authToken must not exceed 1024 characters") String authToken,
        Boolean enabled) {}
