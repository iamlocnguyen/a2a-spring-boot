package dev.a2a.config;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * Application-level chat reply configuration bound from {@code a2a.chat.*}.
 *
 * @param provider        Active reply backend: {@code stub} (default) or {@code llm}.
 * @param systemPrompt    System instruction prepended to every LLM conversation.
 * @param maxHistoryChars Maximum total characters of recent conversation turns sent to the LLM.
 */
@Validated
@ConfigurationProperties(prefix = "a2a.chat")
public record A2aChatProperties(
        @NotBlank String provider,
        @NotBlank String systemPrompt,
        @Min(500) int maxHistoryChars) {

    public static final String DEFAULT_SYSTEM_PROMPT =
            "You are a helpful assistant. Reply concisely in the same language as the user.";
    public static final int DEFAULT_MAX_HISTORY_CHARS = 24_000;

    /**
     * Applies safe defaults when properties are omitted in partial test contexts.
     */
    public A2aChatProperties {
        if (provider == null || provider.isBlank()) {
            provider = "stub";
        }
        if (systemPrompt == null || systemPrompt.isBlank()) {
            systemPrompt = DEFAULT_SYSTEM_PROMPT;
        }
        if (maxHistoryChars <= 0) {
            maxHistoryChars = DEFAULT_MAX_HISTORY_CHARS;
        }
    }
}
