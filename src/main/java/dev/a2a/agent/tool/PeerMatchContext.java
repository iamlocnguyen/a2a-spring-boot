package dev.a2a.agent.tool;

import java.util.Set;

/**
 * In-memory, non-serialized matching context built once per LOCAL_UI run from the user's message
 * and retrieved personal memories. Used strictly as a server-side ranking prior in PeerMatcher
 * and never returned in tool outputs or sent to external peers.
 */
public record PeerMatchContext(
        Set<String> userMessageTokens,
        Set<String> memoryTokens
) {
    public static final PeerMatchContext EMPTY = new PeerMatchContext(Set.of(), Set.of());

    public PeerMatchContext {
        userMessageTokens = userMessageTokens == null ? Set.of() : Set.copyOf(userMessageTokens);
        memoryTokens = memoryTokens == null ? Set.of() : Set.copyOf(memoryTokens);
    }
}
