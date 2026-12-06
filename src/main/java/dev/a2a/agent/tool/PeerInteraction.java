package dev.a2a.agent.tool;

import java.util.UUID;

/**
 * Whitelisted, sanitized projection of a peer A2A interaction during an agent run.
 */
public record PeerInteraction(
        UUID peerId,
        String peerName,
        String requestSummary,
        String replyText,
        String state,
        String errorCode,
        boolean untrusted,
        boolean truncated
) {}
