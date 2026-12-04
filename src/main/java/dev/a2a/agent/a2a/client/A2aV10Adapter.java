package dev.a2a.agent.a2a.client;

import dev.a2a.agent.a2a.client.PeerCallException.Code;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * A2A v1.0 wire adapter (supportedInterfaces JSONRPC, SendMessage, GetTask).
 */
public class A2aV10Adapter implements A2aProtocolAdapter {

    @Override
    public String protocolVersion() {
        return "1.0";
    }

    @Override
    public boolean supports(JsonNode cardRoot) {
        if (cardRoot == null || !cardRoot.isObject()) {
            return false;
        }
        JsonNode interfaces = cardRoot.path("supportedInterfaces");
        return interfaces.isArray() && !interfaces.isEmpty();
    }

    @Override
    public String extractRpcUrl(JsonNode cardRoot, String normalizedBaseUrl, PeerUrlPolicy urlPolicy) {
        JsonNode interfaces = cardRoot.path("supportedInterfaces");
        if (!interfaces.isArray() || interfaces.isEmpty()) {
            throw new PeerCallException(Code.UNSUPPORTED_INTERFACE, "Peer Agent Card declared no supportedInterfaces.");
        }
        for (JsonNode iface : interfaces) {
            String binding = iface.path("protocolBinding").asString("").trim();
            if ("JSONRPC".equalsIgnoreCase(binding)) {
                String url = iface.path("url").asString("").trim();
                if (!url.isEmpty()) {
                    return urlPolicy.validateSameOriginEndpoint(normalizedBaseUrl, url);
                }
            }
        }
        throw new PeerCallException(
                Code.UNSUPPORTED_INTERFACE,
                "Peer Agent Card does not advertise a JSONRPC interface."
        );
    }

    @Override
    public ObjectNode buildSendMessageRequest(JsonMapper json, String rpcId, String message, String contextId) {
        ObjectNode root = json.createObjectNode();
        root.put("jsonrpc", "2.0");
        root.put("id", rpcId);
        root.put("method", "SendMessage");

        ObjectNode msgNode = root.putObject("params").putObject("message");
        msgNode.put("role", "ROLE_USER");
        if (contextId != null && !contextId.isBlank()) {
            msgNode.put("contextId", contextId);
        }
        msgNode.putArray("parts")
                .addObject()
                .put("text", message);
        return root;
    }

    @Override
    public ObjectNode buildGetTaskRequest(JsonMapper json, String rpcId, String taskId) {
        ObjectNode root = json.createObjectNode();
        root.put("jsonrpc", "2.0");
        root.put("id", rpcId);
        root.put("method", "GetTask");
        root.putObject("params").put("id", taskId);
        return root;
    }

    @Override
    public PeerReply parseRpcResponse(JsonNode rpcRoot, int maxResultChars) {
        JsonNode result = A2aProtocolSupport.requireResultObject(rpcRoot);
        return A2aProtocolSupport.extractTaskOrMessageReply(protocolVersion(), result, maxResultChars);
    }
}
