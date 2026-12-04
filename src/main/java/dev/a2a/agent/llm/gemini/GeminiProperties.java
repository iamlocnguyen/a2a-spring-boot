package dev.a2a.agent.llm.gemini;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Gemini API configuration bound from app.gemini.* and .env.
 */
@ConfigurationProperties("app.gemini")
public record GeminiProperties(String apiKey, String model, String baseUrl) {

    @Override
    public String toString() {
        return "GeminiProperties[model=" + model + ", baseUrl=" + baseUrl + "]";
    }
}
