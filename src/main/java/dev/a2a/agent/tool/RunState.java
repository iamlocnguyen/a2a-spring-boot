package dev.a2a.agent.tool;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;

/**
 * Per-run execution state tracking peer delegation quota, run deadline, and untrusted-data tainting.
 */
public final class RunState {

    private final Instant deadline;
    private final int maxPeerCalls;
    private int peerCallsUsed;
    private boolean tainted;

    public RunState() {
        this(null, 4, false);
    }

    public RunState(Instant deadline, int maxPeerCalls, boolean initiallyTainted) {
        this.deadline = deadline;
        this.maxPeerCalls = Math.max(0, maxPeerCalls);
        this.tainted = initiallyTainted;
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
