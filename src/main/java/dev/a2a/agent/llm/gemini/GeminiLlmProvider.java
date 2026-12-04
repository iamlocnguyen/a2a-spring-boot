package dev.a2a.agent.llm.gemini;

import dev.a2a.agent.llm.LlmException;
import dev.a2a.agent.llm.LlmException.Code;
import dev.a2a.agent.llm.LlmMessage;
import dev.a2a.agent.llm.LlmMessage.ToolCall;
import dev.a2a.agent.llm.LlmMessage.ToolResult;
import dev.a2a.agent.llm.LlmProvider;
import dev.a2a.agent.llm.LlmReply;
import dev.a2a.agent.tool.ToolDefinition;
import java.util.ArrayList;
import java.util.List;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * Gemini REST API implementation of LlmProvider using strict JsonNode parsing
 * to stay resilient against new provider fields under global fail-on-unknown-properties.
 */
@Component
public class GeminiLlmProvider implements LlmProvider {

    private final RestClient client;
    private final GeminiProperties props;
    private final JsonMapper json;

    public GeminiLlmProvider(
            @Qualifier("geminiRestClient") RestClient client,
            GeminiProperties props,
            JsonMapper json
    ) {
        this.client = client;
        this.props = props;
        this.json = json;
    }

    @Override
    public LlmReply generate(String systemPrompt, List<LlmMessage> messages, List<ToolDefinition> tools) {
        if (props.apiKey() == null || props.apiKey().isBlank()) {
            throw new LlmException(Code.NOT_CONFIGURED);
        }
        String body = json.writeValueAsString(toRequest(systemPrompt, messages, tools));
        try {
            String raw = client.post()
                    .uri("/v1beta/models/{model}:generateContent", props.model())
                    .header("x-goog-api-key", props.apiKey())
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(body)
                    .retrieve()
                    .body(String.class);
            return parse(raw);
        } catch (RestClientResponseException ex) {
            throw new LlmException(switch (ex.getStatusCode().value()) {
                case 401, 403 -> Code.AUTH;
                case 429 -> Code.RATE_LIMITED;
                case 400, 404 -> Code.BAD_RESPONSE;
                default -> Code.UNAVAILABLE;
            });
        } catch (RestClientException ex) {
            throw new LlmException(Code.UNAVAILABLE);
        }
    }

    private ObjectNode toRequest(String systemPrompt, List<LlmMessage> messages, List<ToolDefinition> tools) {
        ObjectNode root = json.createObjectNode();
        if (systemPrompt != null && !systemPrompt.isBlank()) {
            root.putObject("systemInstruction")
                    .putArray("parts")
                    .addObject()
                    .put("text", systemPrompt);
        }

        ArrayNode contents = root.putArray("contents");
        for (LlmMessage message : messages) {
            switch (message) {
                case LlmMessage.User u -> contents.addObject()
                        .put("role", "user")
                        .putArray("parts")
                        .addObject()
                        .put("text", u.text());
                case LlmMessage.Assistant a -> contents.addObject()
                        .put("role", "model")
                        .putArray("parts")
                        .addObject()
                        .put("text", a.text());
                case LlmMessage.ModelCalls c -> contents.add(c.opaque());
                case LlmMessage.ToolResults r -> {
                    ArrayNode parts = contents.addObject()
                            .put("role", "user")
                            .putArray("parts");
                    for (ToolResult result : r.results()) {
                        ObjectNode fr = parts.addObject().putObject("functionResponse");
                        fr.put("name", result.call().name());
                        if (result.call().id() != null && !result.call().id().isEmpty()) {
                            fr.put("id", result.call().id());
                        }
                        fr.set("response", json.valueToTree(result.response()));
                    }
                }
            }
        }

        if (tools != null && !tools.isEmpty()) {
            ArrayNode declarations = root.putArray("tools")
                    .addObject()
                    .putArray("functionDeclarations");
            for (ToolDefinition tool : tools) {
                ObjectNode declaration = declarations.addObject();
                declaration.put("name", tool.name());
                declaration.put("description", tool.description());
                declaration.set("parameters", json.valueToTree(tool.parameters()));
            }
        }
        return root;
    }

    private LlmReply parse(String raw) {
        if (raw == null || raw.isBlank()) {
            throw new LlmException(Code.BAD_RESPONSE);
        }
        JsonNode root;
        try {
            root = json.readTree(raw);
        } catch (JacksonException ex) {
            throw new LlmException(Code.BAD_RESPONSE);
        }

        if (!root.path("promptFeedback").path("blockReason").asString("").isEmpty()) {
            throw new LlmException(Code.BLOCKED);
        }

        JsonNode candidates = root.path("candidates");
        if (!candidates.isArray() || candidates.isEmpty()) {
            throw new LlmException(Code.BAD_RESPONSE);
        }

        JsonNode candidate = candidates.path(0);
        String finishReason = candidate.path("finishReason").asString("");
        if (!"STOP".equals(finishReason)) {
            if ("SAFETY".equals(finishReason) || "PROHIBITED_CONTENT".equals(finishReason)) {
                throw new LlmException(Code.BLOCKED);
            }
            throw new LlmException(Code.BAD_RESPONSE);
        }

        JsonNode content = candidate.path("content");
        StringBuilder text = new StringBuilder();
        List<ToolCall> calls = new ArrayList<>();
        for (JsonNode part : content.path("parts")) {
            if (part.has("functionCall")) {
                JsonNode fc = part.path("functionCall");
                String name = fc.path("name").asString("");
                JsonNode args = fc.has("args") ? fc.path("args") : json.createObjectNode();
                if (name.isEmpty() || !args.isObject()) {
                    throw new LlmException(Code.BAD_RESPONSE);
                }
                calls.add(new ToolCall(fc.path("id").asString(""), name, args));
            } else if (part.has("text") && !part.path("thought").asBoolean(false)) {
                text.append(part.path("text").asString(""));
            }
        }

        if (calls.isEmpty() && text.isEmpty()) {
            throw new LlmException(Code.BAD_RESPONSE);
        }
        return new LlmReply(text.toString(), List.copyOf(calls), content);
    }
}
