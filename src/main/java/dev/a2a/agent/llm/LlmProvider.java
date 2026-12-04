package dev.a2a.agent.llm;

import dev.a2a.agent.tool.ToolDefinition;
import java.util.List;

/**
 * Abstraction for any LLM backend (Gemini, OpenAI, Ollama, etc.).
 */
public interface LlmProvider {

    LlmReply generate(String systemPrompt, List<LlmMessage> messages, List<ToolDefinition> tools);
}
