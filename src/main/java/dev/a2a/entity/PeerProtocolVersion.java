package dev.a2a.entity;

/**
 * Supported A2A wire protocol versions for outbound peer communication.
 */
public enum PeerProtocolVersion {
    /** Automatically detect v0.3 vs v1.0 from the peer's Agent Card. */
    AUTO,
    /** A2A v0.3 JSON-RPC dialect ({@code message/send}, {@code tasks/get}, {@code parts[].kind="text"}). */
    V0_3,
    /** A2A v1.0 JSON-RPC dialect ({@code SendMessage}, {@code GetTask}, {@code A2A-Version} header). */
    V1_0
}
