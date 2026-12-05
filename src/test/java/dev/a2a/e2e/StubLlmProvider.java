package dev.a2a.e2e;

import dev.a2a.agent.llm.LlmException;
import dev.a2a.agent.llm.LlmException.Code;
import dev.a2a.agent.llm.LlmMessage;
import dev.a2a.agent.llm.LlmMessage.ToolCall;
import dev.a2a.agent.llm.LlmMessage.ToolResults;
import dev.a2a.agent.llm.LlmProvider;
import dev.a2a.agent.llm.LlmReply;
import dev.a2a.agent.tool.ToolDefinition;
import java.util.List;
import org.springframework.context.annotation.Primary;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * Deterministic LlmProvider active ONLY under @Profile("e2e") for Playwright and multi-agent IT runs.
 */
@Component
@Primary
@Profile("e2e")
public class StubLlmProvider implements LlmProvider {

    private final JsonMapper json;

    public StubLlmProvider(JsonMapper json) {
        this.json = json;
    }

    @Override
    public LlmReply generate(String systemPrompt, List<LlmMessage> messages, List<ToolDefinition> tools) {
        String lastUser = messages.stream()
                .filter(m -> m instanceof LlmMessage.User)
                .map(m -> ((LlmMessage.User) m).text())
                .reduce((a, b) -> b)
                .orElse("");

        if (lastUser.contains("[e2e:llm-error]")) {
            throw new LlmException(Code.UNAVAILABLE);
        }

        // Deterministic multi-step A2A delegation flow
        if (lastUser.contains("[e2e:peer]") || lastUser.contains("[e2e:peer-then-memory]")) {
            ToolResults lastResults = messages.stream()
                    .filter(m -> m instanceof ToolResults)
                    .map(m -> (ToolResults) m)
                    .reduce((a, b) -> b)
                    .orElse(null);

            if (lastResults == null) {
                return singleCall("c1", "a2a_list_peers", json.createObjectNode());
            }
            var firstResult = lastResults.results().getFirst();
            if ("a2a_list_peers".equals(firstResult.call().name())) {
                String peerId = extractFirstReadyPeerId(firstResult.response());
                if (peerId == null) {
                    return new LlmReply("No ready peer agents found.", List.of(), null);
                }
                ObjectNode args = json.createObjectNode();
                args.put("peerId", peerId);
                args.put("message", lastUser);
                return singleCall("c2", "a2a_ask_peer", args);
            }
            if ("a2a_ask_peer".equals(firstResult.call().name())) {
                if (lastUser.contains("[e2e:peer-then-memory]")) {
                    ObjectNode args = json.createObjectNode();
                    args.put("category", "preference");
                    args.put("content", "Should be blocked while tainted");
                    return singleCall("c3", "memory_save", args);
                }
                JsonNode respNode = unwrapResult(json.valueToTree(firstResult.response()));
                String peerReply = respNode.path("reply").asString("");
                return new LlmReply("Orchestrator received from peer: " + peerReply, List.of(), null);
            }
            if ("memory_save".equals(firstResult.call().name())) {
                JsonNode respNode = json.valueToTree(firstResult.response());
                return new LlmReply("Peer asked; memory_save outcome: " + respNode.path("error").asString("OK"),
                        List.of(), null);
            }
        }

        if (systemPrompt != null && systemPrompt.contains("Personal Memory Context (untrusted data):")) {
            int idx = systemPrompt.indexOf("Personal Memory Context (untrusted data):");
            String snippet = systemPrompt.substring(idx).trim();
            return new LlmReply("Stub reply with memory -> " + snippet, List.of(), null);
        }

        return new LlmReply("Stub reply: " + lastUser, List.of(), null);
    }

    private LlmReply singleCall(String id, String name, ObjectNode args) {
        return new LlmReply("", List.of(new ToolCall(id, name, args)), null);
    }

    private JsonNode unwrapResult(JsonNode node) {
        return node.has("result") && node.get("result").isObject() ? node.get("result") : node;
    }

    private String extractFirstReadyPeerId(Object response) {
        JsonNode node = unwrapResult(json.valueToTree(response));
        for (JsonNode peer : node.path("peers")) {
            if ("READY".equals(peer.path("status").asString(""))) {
                return peer.path("peerId").asString(null);
            }
        }
        return null;
    }
}
