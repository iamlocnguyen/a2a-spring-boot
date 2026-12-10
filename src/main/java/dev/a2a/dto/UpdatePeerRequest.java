package dev.a2a.dto;

import dev.a2a.entity.PeerProtocolVersion;
import jakarta.validation.constraints.Size;

/**
 * Partial update request body for modifying a registered peer agent ({@code PATCH /api/peers/{id}}).
 *
 * <p>Null fields are left unchanged. For {@code authToken}: {@code null} preserves the existing
 * token, {@code ""} clears the token, and any non-blank string replaces it.
 *
 * @param name            Optional new display name.
 * @param baseUrl         Optional new base URL (resets cached discovery state).
 * @param protocolVersion Optional new protocol preference.
 * @param authToken       Optional new bearer token ({@code ""} clears stored token).
 * @param enabled         Optional enabled toggle.
 */
public record UpdatePeerRequest(
        @Size(max = 120, message = "name must not exceed 120 characters") String name,
        @Size(max = 2048, message = "baseUrl must not exceed 2048 characters") String baseUrl,
        PeerProtocolVersion protocolVersion,
        @Size(max = 1024, message = "authToken must not exceed 1024 characters") String authToken,
        Boolean enabled) {}
