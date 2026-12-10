package dev.a2a.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * Request body for directly invoking a peer agent ({@code POST /api/peers/{id}/ask}).
 *
 * @param message   Question or task text to send to the peer (1..4000 chars).
 * @param contextId Optional A2A context ID to continue an existing remote conversation.
 */
public record PeerAskRequest(
        @NotBlank(message = "message must not be blank")
        @Size(max = 4000, message = "message must not exceed 4000 characters")
        String message,
        @Size(max = 128, message = "contextId must not exceed 128 characters") String contextId) {}
