package dev.a2a.service;

import dev.a2a.dto.PeerCard;
import dev.a2a.dto.PeerReply;
import dev.a2a.entity.PeerProtocolVersion;

/**
 * Outbound A2A protocol client for discovering peer Agent Cards and invoking peer tasks/messages.
 */
public interface OutboundA2aClient {

    /**
     * Immutable connection target passed to {@link #sendMessage} so HTTP calls never touch JPA entities.
     *
     * @param baseUrl     Normalized peer base URL.
     * @param rpcUrl      Validated JSON-RPC endpoint URL (falls back to {@code baseUrl} if null).
     * @param protocol    Effective protocol dialect ({@link PeerProtocolVersion#V0_3} or {@link PeerProtocolVersion#V1_0}).
     * @param bearerToken Optional decrypted bearer token (nullable).
     */
    record PeerTarget(String baseUrl, String rpcUrl, PeerProtocolVersion protocol, String bearerToken) {}

    /**
     * Fetches and validates a peer's Agent Card from {@code /.well-known/agent-card.json}
     * (falling back to {@code /.well-known/agent.json} on HTTP 404).
     *
     * @param normalizedBaseUrl Normalized base URL of the peer.
     * @param bearerToken       Optional decrypted bearer token (nullable).
     * @return Parsed and validated {@link PeerCard}.
     */
    PeerCard discover(String normalizedBaseUrl, String bearerToken);

    /**
     * Sends a text message to a peer using JSON-RPC 2.0 (A2A v0.3 {@code message/send} or v1.0 {@code SendMessage}),
     * polling {@code tasks/get} / {@code GetTask} a bounded number of times if the peer returns {@code working}.
     *
     * @param target    Immutable connection target.
     * @param text      Message text to send to the peer.
     * @param contextId Optional A2A context ID to continue an existing conversation.
     * @return Normalized {@link PeerReply}.
     */
    PeerReply sendMessage(PeerTarget target, String text, String contextId);
}
