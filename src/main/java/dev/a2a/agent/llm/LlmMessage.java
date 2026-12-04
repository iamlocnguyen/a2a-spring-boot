package dev.a2a.agent.llm;

import java.util.List;
import java.util.Map;
import tools.jackson.databind.JsonNode;

/**
 * Provider-neutral conversation message types for LLM tool-calling loops.
 */
public sealed interface LlmMessage {

    record User(String text) implements LlmMessage {}

    record Assistant(String text) implements LlmMessage {}

    /**
     * Opaque provider-specific model turn payload (preserved verbatim within a turn
     * so provider metadata such as Gemini thoughtSignature is never lost).
     */
    record ModelCalls(JsonNode opaque) implements LlmMessage {}

    record ToolResults(List<ToolResult> results) implements LlmMessage {}

    record ToolCall(String id, String name, JsonNode args) {}

    record ToolResult(ToolCall call, Map<String, Object> response) {}
}
