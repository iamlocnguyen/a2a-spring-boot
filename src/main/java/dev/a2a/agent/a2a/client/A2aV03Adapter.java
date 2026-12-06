package dev.a2a.agent.a2a.client;

import dev.a2a.agent.a2a.client.PeerCallException.Code;
import java.util.UUID;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * Legacy A2A v0.3 wire adapter (card.url, message/send, tasks/get).
 */
public class A2aV03Adapter implements A2aProtocolAdapter {

    @Override
    public String protocolVersion() {
        return "0.3";
    }

    @Override
    public boolean supports(JsonNode cardRoot) {
        if (cardRoot == null || !cardRoot.isObject()) {
            return false;
        }
        if (cardRoot.path("supportedInterfaces").isArray() && !cardRoot.path("supportedInterfaces").isEmpty()) {
            return false;
        }
        return !cardRoot.path("url").asString("").isBlank();
    }

    @Override
    public String extractRpcUrl(JsonNode cardRoot, String normalizedBaseUrl, PeerUrlPolicy urlPolicy) {
        String candidate = cardRoot.path("url").asString("").trim();
        if (candidate.isEmpty()) {
            throw new PeerCallException(Code.INVALID_RESPONSE, "Peer Agent Card is missing an RPC url.");
        }
        return urlPolicy.validateSameOriginEndpoint(normalizedBaseUrl, candidate);
    }

    @Override
    public ObjectNode buildSendMessageRequest(JsonMapper json, String rpcId, String message, String contextId) {
        ObjectNode root = json.createObjectNode();
        root.put("jsonrpc", "2.0");
        root.put("id", rpcId);
        root.put("method", "message/send");

        ObjectNode params = root.putObject("params");
        if (contextId != null && !contextId.isBlank()) {
            params.put("contextId", contextId);
        }
        ObjectNode msgNode = params.putObject("message");
        msgNode.put("role", "user");
        msgNode.put("messageId", UUID.randomUUID().toString());
        msgNode.putArray("parts")
                .addObject()
                .put("kind", "text")
                .put("text", message);
        return root;
    }

    @Override
    public ObjectNode buildGetTaskRequest(JsonMapper json, String rpcId, String taskId) {
        ObjectNode root = json.createObjectNode();
        root.put("jsonrpc", "2.0");
        root.put("id", rpcId);
        root.put("method", "tasks/get");
        root.putObject("params").put("id", taskId);
        return root;
    }

    @Override
    public PeerReply parseRpcResponse(JsonNode rpcRoot, int maxResultChars) {
        JsonNode result = A2aProtocolSupport.requireResultObject(rpcRoot);
        return A2aProtocolSupport.extractTaskOrMessageReply(protocolVersion(), result, maxResultChars);
    }
}
