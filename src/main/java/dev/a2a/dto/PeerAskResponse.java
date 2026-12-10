package dev.a2a.dto;

import java.util.UUID;

/**
 * Response body returned by {@code POST /api/peers/{id}/ask}.
 *
 * @param peerId    UUID of the peer agent invoked.
 * @param peerName  Display name of the peer agent.
 * @param taskId    Remote A2A task ID (nullable).
 * @param contextId Remote A2A context ID (nullable).
 * @param state     Normalized A2A task state.
 * @param reply     Sanitized plain-text reply from the peer.
 */
public record PeerAskResponse(
        UUID peerId, String peerName, String taskId, String contextId, String state, String reply) {}
