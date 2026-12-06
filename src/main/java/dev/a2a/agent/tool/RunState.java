package dev.a2a.agent.tool;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * Per-run execution state tracking peer delegation quota, run deadline, allowed peers,
 * untrusted-data tainting, and sanitized peer collaboration traces.
 */
public final class RunState {

    private final Instant deadline;
    private final int maxPeerCalls;
    private final Set<UUID> allowedPeerIds;
    private final PeerMatchContext peerMatchContext;
    private final List<PeerInteraction> peerInteractions = new ArrayList<>();
    private int peerCallsUsed;
    private boolean tainted;

    public RunState() {
        this(null, 4, false, null, PeerMatchContext.EMPTY);
    }

    public RunState(Instant deadline, int maxPeerCalls, boolean initiallyTainted) {
        this(deadline, maxPeerCalls, initiallyTainted, null, PeerMatchContext.EMPTY);
    }

    public RunState(Instant deadline, int maxPeerCalls, boolean initiallyTainted, Set<UUID> allowedPeerIds) {
        this(deadline, maxPeerCalls, initiallyTainted, allowedPeerIds, PeerMatchContext.EMPTY);
    }

    public RunState(
            Instant deadline,
            int maxPeerCalls,
            boolean initiallyTainted,
            Set<UUID> allowedPeerIds,
            PeerMatchContext peerMatchContext
    ) {
        this.deadline = deadline;
        this.maxPeerCalls = Math.max(0, maxPeerCalls);
        this.tainted = initiallyTainted;
        this.allowedPeerIds = allowedPeerIds == null ? null : Set.copyOf(allowedPeerIds);
        this.peerMatchContext = peerMatchContext == null ? PeerMatchContext.EMPTY : peerMatchContext;
    }

    public Set<UUID> allowedPeerIds() {
        return allowedPeerIds;
    }

    public PeerMatchContext peerMatchContext() {
        return peerMatchContext;
    }

    public boolean isPeerAllowed(UUID peerId) {
        if (allowedPeerIds == null) {
            return true;
        }
        return peerId != null && allowedPeerIds.contains(peerId);
    }

    public void recordPeerInteraction(PeerInteraction interaction) {
        if (interaction != null) {
            peerInteractions.add(interaction);
        }
    }

    public List<PeerInteraction> peerInteractions() {
        return List.copyOf(peerInteractions);
    }

    public Instant deadline() {
        return deadline;
    }

    public int maxPeerCalls() {
        return maxPeerCalls;
    }

    public int peerCallsUsed() {
        return peerCallsUsed;
    }

    public boolean isTainted() {
        return tainted;
    }

    public void markTainted() {
        this.tainted = true;
    }

    public boolean tryConsumePeerCall() {
        if (peerCallsUsed >= maxPeerCalls) {
            return false;
        }
        peerCallsUsed++;
        return true;
    }

    public Duration remainingTime(Clock clock) {
        Objects.requireNonNull(clock, "clock");
        if (deadline == null) {
            return Duration.ofSeconds(30);
        }
        Duration remaining = Duration.between(clock.instant(), deadline);
        return remaining.isNegative() ? Duration.ZERO : remaining;
    }
}
