package dev.a2a.agent.a2a.client;

import dev.a2a.agent.a2a.client.PeerCallException.Code;
import java.util.Locale;
import tools.jackson.databind.JsonNode;

/**
 * Shared JSON-RPC and text-part extraction helpers for A2A protocol adapters.
 */
final class A2aProtocolSupport {

    private A2aProtocolSupport() {
    }

    static JsonNode requireResultObject(JsonNode rpcRoot) {
        if (rpcRoot == null || !rpcRoot.isObject()) {
            throw new PeerCallException(Code.INVALID_RESPONSE, "Peer returned a non-object JSON-RPC response.");
        }
        JsonNode errorNode = rpcRoot.get("error");
        if (errorNode != null && !errorNode.isNull() && !errorNode.isMissingNode()) {
            int errorCode = errorNode.path("code").asInt(0);
            if (errorCode == -32001 || errorCode == -32002) {
                throw new PeerCallException(Code.PEER_AUTH_FAILED, "Peer rejected A2A request credentials.");
            }
            throw new PeerCallException(Code.PEER_ERROR, "Peer returned A2A JSON-RPC error code " + errorCode + ".");
        }
        JsonNode result = rpcRoot.get("result");
        if (result == null || !result.isObject()) {
            throw new PeerCallException(Code.INVALID_RESPONSE, "Peer JSON-RPC response did not include a result object.");
        }
        return result;
    }

    static PeerReply extractTaskOrMessageReply(
            String protocolVersion,
            JsonNode resultNode,
            int maxResultChars
    ) {
        JsonNode taskNode = resultNode.has("task") && resultNode.get("task").isObject()
                ? resultNode.get("task")
                : resultNode;
        JsonNode directMessageNode = resultNode.has("message") && resultNode.get("message").isObject()
                ? resultNode.get("message")
                : resultNode;

        String taskId = nonBlankText(taskNode.path("id"));
        String contextId = nonBlankText(taskNode.path("contextId"));

        if (taskNode.has("status") && taskNode.get("status").isObject()) {
            JsonNode status = taskNode.get("status");
            String state = normalizeState(status.path("state").asString(""));
            StringBuilder text = new StringBuilder();
            appendPartsText(status.path("message").path("parts"), text);
            appendArtifactsText(taskNode.path("artifacts"), text);
            return buildReply(protocolVersion, state, taskId, contextId, text.toString(), maxResultChars);
        }

        if (directMessageNode.has("parts") && directMessageNode.get("parts").isArray()) {
            StringBuilder text = new StringBuilder();
            appendPartsText(directMessageNode.path("parts"), text);
            String msgContext = nonBlankText(directMessageNode.path("contextId"));
            return buildReply(
                    protocolVersion,
                    "completed",
                    taskId,
                    contextId != null ? contextId : msgContext,
                    text.toString(),
                    maxResultChars
            );
        }

        throw new PeerCallException(Code.INVALID_RESPONSE, "Peer A2A result contained neither task status nor message parts.");
    }

    static void appendArtifactsText(JsonNode artifactsNode, StringBuilder sb) {
        if (!artifactsNode.isArray()) {
            return;
        }
        for (JsonNode artifact : artifactsNode) {
            appendPartsText(artifact.path("parts"), sb);
        }
    }

    static void appendPartsText(JsonNode partsNode, StringBuilder sb) {
        if (!partsNode.isArray()) {
            return;
        }
        for (JsonNode part : partsNode) {
            if (!part.isObject()) {
                continue;
            }
            // Ignore file/url parts safely; only extract plain text content.
            String type = part.path("type").asString("");
            String kind = part.path("kind").asString("");
            boolean isTextPart = "text".equalsIgnoreCase(type)
                    || "text".equalsIgnoreCase(kind)
                    || (type.isEmpty() && kind.isEmpty() && part.has("text"));
            if (isTextPart && part.path("text").isString()) {
                String value = part.path("text").asString("");
                if (!value.isBlank()) {
                    if (!sb.isEmpty()) {
                        sb.append('\n');
                    }
                    sb.append(value);
                }
            }
        }
    }

    static String normalizeState(String rawState) {
        if (rawState == null || rawState.isBlank()) {
            return "unknown";
        }
        String normalized = rawState.trim().toUpperCase(Locale.ROOT);
        if (normalized.startsWith("TASK_STATE_")) {
            normalized = normalized.substring("TASK_STATE_".length());
        }
        return normalized.toLowerCase(Locale.ROOT).replace('_', '-');
    }

    private static PeerReply buildReply(
            String protocolVersion,
            String state,
            String taskId,
            String contextId,
            String rawText,
            int maxResultChars
    ) {
        String safeText = rawText == null ? "" : rawText;
        boolean truncated = false;
        if (safeText.length() > maxResultChars) {
            safeText = safeText.substring(0, maxResultChars);
            truncated = true;
        }
        return new PeerReply(protocolVersion, state, taskId, contextId, safeText, truncated);
    }

    private static String nonBlankText(JsonNode node) {
        if (node == null || !node.isString()) {
            return null;
        }
        String value = node.asString("").trim();
        return value.isEmpty() ? null : value;
    }
}
