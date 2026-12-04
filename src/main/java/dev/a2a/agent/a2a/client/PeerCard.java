package dev.a2a.agent.a2a.client;

import java.util.List;

/**
 * Validated representation of a remote peer's A2A Agent Card.
 */
public record PeerCard(
        String name,
        String description,
        String protocolVersion,
        String rpcUrl,
        List<PeerSkill> skills,
        String canonicalJson
) {
    public record PeerSkill(
            String id,
            String name,
            String description,
            List<String> tags
    ) {}
}
