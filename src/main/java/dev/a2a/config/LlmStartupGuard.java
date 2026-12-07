package dev.a2a.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;

/**
 * Fails fast on startup when {@code a2a.chat.provider=llm} is enabled without Gemini credentials.
 *
 * <p>Prevents silent startup followed by runtime 401/credential errors when {@code GEMINI_API_KEY}
 * is forgotten in production or local runs.
 */
@Configuration
@ConditionalOnProperty(name = "a2a.chat.provider", havingValue = "llm")
public class LlmStartupGuard {

    /**
     * Validates that either a Gemini API key or a Vertex AI project ID is configured.
     *
     * @param apiKey    Value of {@code spring.ai.google.genai.api-key}.
     * @param projectId Value of {@code spring.ai.google.genai.project-id} (Vertex AI mode).
     * @param chatModel Value of {@code spring.ai.model.chat}.
     * @throws IllegalStateException if credentials are missing or {@code spring.ai.model.chat} is disabled.
     */
    public LlmStartupGuard(
            @Value("${spring.ai.google.genai.api-key:}") String apiKey,
            @Value("${spring.ai.google.genai.project-id:}") String projectId,
            @Value("${spring.ai.model.chat:none}") String chatModel) {
        if ("none".equalsIgnoreCase(chatModel.strip())) {
            throw new IllegalStateException(
                    "a2a.chat.provider=llm requires spring.ai.model.chat=google-genai (not 'none').");
        }
        if (apiKey.isBlank() && projectId.isBlank()) {
            throw new IllegalStateException(
                    "a2a.chat.provider=llm requires GEMINI_API_KEY (spring.ai.google.genai.api-key) "
                            + "or Vertex AI project-id.");
        }
    }
}
