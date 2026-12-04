package dev.a2a.agent.a2a.client;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * Version-specific A2A protocol wire adapter for card extraction and JSON-RPC messaging.
 */
public interface A2aProtocolAdapter {

    String protocolVersion();

    boolean supports(JsonNode cardRoot);

    String extractRpcUrl(JsonNode cardRoot, String normalizedBaseUrl, PeerUrlPolicy urlPolicy);

    ObjectNode buildSendMessageRequest(JsonMapper json, String rpcId, String message, String contextId);

    ObjectNode buildGetTaskRequest(JsonMapper json, String rpcId, String taskId);

    PeerReply parseRpcResponse(JsonNode rpcRoot, int maxResultChars);
}
