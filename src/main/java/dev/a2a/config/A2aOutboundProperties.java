package dev.a2a.config;

import jakarta.validation.constraints.Min;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * Configuration properties for Outbound A2A peer communication bound from {@code a2a.outbound.*}.
 *
 * @param allowLoopback       Whether loopback/private network addresses are permitted (default {@code false}; enable only in local dev/test).
 * @param connectTimeoutMs    TCP connect timeout in milliseconds for outbound peer calls.
 * @param readTimeoutMs       HTTP read/response timeout in milliseconds (kept shorter than LLM timeout).
 * @param maxResponseBytes    Maximum response body size in bytes read from a peer (anti-body-bomb guard).
 * @param maxPeers            Maximum number of registered peer agents allowed in the database.
 * @param maxToolCallsPerTurn Maximum {@code askPeer} invocations allowed in a single chat turn.
 * @param toolsEnabled        Whether Spring AI {@code @Tool} peer methods are attached to {@code LlmChatReplyGenerator}.
 * @param peerOnly            When {@code true}, {@code LlmChatReplyGenerator} only answers via a successful peer call and blocks self-answering.
 * @param tokenEncryptionKey  Optional Base64-encoded 32-byte AES-256 key ({@code A2A_PEER_TOKEN_KEY}) for encrypting peer bearer tokens at rest.
 */
@Validated
@ConfigurationProperties(prefix = "a2a.outbound")
public record A2aOutboundProperties(
        boolean allowLoopback,
        @Min(500) int connectTimeoutMs,
        @Min(1000) int readTimeoutMs,
        @Min(4096) int maxResponseBytes,
        @Min(1) int maxPeers,
        @Min(1) int maxToolCallsPerTurn,
        boolean toolsEnabled,
        boolean peerOnly,
        String tokenEncryptionKey) {

    public static final int DEFAULT_CONNECT_TIMEOUT_MS = 3_000;
    public static final int DEFAULT_READ_TIMEOUT_MS = 20_000;
    public static final int DEFAULT_MAX_RESPONSE_BYTES = 262_144;
    public static final int DEFAULT_MAX_PEERS = 50;
    public static final int DEFAULT_MAX_TOOL_CALLS_PER_TURN = 3;

    /**
     * Applies safe defaults when properties are omitted in partial test contexts.
     */
    public A2aOutboundProperties {
        if (connectTimeoutMs <= 0) {
            connectTimeoutMs = DEFAULT_CONNECT_TIMEOUT_MS;
        }
        if (readTimeoutMs <= 0) {
            readTimeoutMs = DEFAULT_READ_TIMEOUT_MS;
        }
        if (maxResponseBytes <= 0) {
            maxResponseBytes = DEFAULT_MAX_RESPONSE_BYTES;
        }
        if (maxPeers <= 0) {
            maxPeers = DEFAULT_MAX_PEERS;
        }
        if (maxToolCallsPerTurn <= 0) {
            maxToolCallsPerTurn = DEFAULT_MAX_TOOL_CALLS_PER_TURN;
        }
    }
}
