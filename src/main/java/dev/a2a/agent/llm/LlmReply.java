package dev.a2a.agent.llm;

import dev.a2a.agent.llm.LlmMessage.ToolCall;
import java.util.List;
import tools.jackson.databind.JsonNode;

/**
 * Normalized response from an LLM provider.
 */
public record LlmReply(String text, List<ToolCall> calls, JsonNode opaque) {}
