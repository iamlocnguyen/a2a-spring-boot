package dev.a2a.entity;

/**
 * Operational readiness status of a registered external A2A peer agent.
 */
public enum PeerStatus {
    /** Registered locally, Agent Card has not been discovered yet. */
    NEW,
    /** Agent Card discovered and peer is ready for outbound calls. */
    READY,
    /** Last discovery or outbound call failed; see {@code lastError} for safe error code. */
    ERROR
}
