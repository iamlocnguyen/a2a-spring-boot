package dev.a2a.dto;

import dev.a2a.entity.PeerProtocolVersion;
import java.util.List;

/**
 * Normalized A2A Agent Card parsed from a peer's {@code /.well-known/agent-card.json} or {@code /.well-known/agent.json}.
 *
 * @param name                  Agent name declared in the card.
 * @param description           Optional agent description.
 * @param rpcUrl                Validated JSON-RPC endpoint URL extracted from the card.
 * @param detectedProtocol      Detected A2A dialect ({@link PeerProtocolVersion#V0_3} or {@link PeerProtocolVersion#V1_0}).
 * @param skills                Bounded list of skills exposed by the peer.
 * @param unsupportedAuthScheme Optional name of an unsupported authentication scheme declared by the card (e.g. {@code oauth2}).
 */
public record PeerCard(
        String name,
        String description,
        String rpcUrl,
        PeerProtocolVersion detectedProtocol,
        List<PeerSkillDto> skills,
        String unsupportedAuthScheme) {

    public PeerCard {
        skills = skills == null ? List.of() : List.copyOf(skills);
    }
}
