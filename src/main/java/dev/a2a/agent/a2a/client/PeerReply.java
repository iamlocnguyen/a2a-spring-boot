package dev.a2a.agent.a2a.client;

/**
 * Normalized response returned by an external A2A peer agent.
 */
public record PeerReply(
        String protocolVersion,
        String state,
        String taskId,
        String contextId,
        String text,
        boolean truncated
) {}
