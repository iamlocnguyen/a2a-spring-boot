package dev.a2a.agent.a2a.client;

import java.time.Duration;

/**
 * Outbound A2A protocol client for discovering peer Agent Cards and sending JSON-RPC messages.
 */
public interface OutboundA2aClient {

    PeerCard discover(String normalizedBaseUrl, String bearerToken);

    PeerReply sendMessage(
            String normalizedBaseUrl,
            String rpcUrl,
            String protocolVersion,
            String bearerToken,
            String message,
            String contextId,
            Duration timeout
    );
}
