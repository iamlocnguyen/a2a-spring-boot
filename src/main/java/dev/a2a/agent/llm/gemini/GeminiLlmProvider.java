package dev.a2a.agent.llm.gemini;

import dev.a2a.agent.llm.LlmException;
import dev.a2a.agent.llm.LlmException.Code;
import dev.a2a.agent.llm.LlmMessage;
import dev.a2a.agent.llm.LlmProvider;
import dev.a2a.agent.llm.LlmReply;
import dev.a2a.agent.tool.ToolDefinition;
import java.util.List;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;
import tools.jackson.databind.json.JsonMapper;

/**
 * Gemini Developer API implementation of LlmProvider using strict JsonNode parsing
 * to stay resilient against new provider fields under global fail-on-unknown-properties.
 */
@Component
@ConditionalOnProperty(name = "app.llm.provider", havingValue = "gemini", matchIfMissing = true)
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
        String body = json.writeValueAsString(GeminiWireCodec.toRequest(systemPrompt, messages, tools, json));
        try {
            String raw = client.post()
                    .uri("/v1beta/models/{model}:generateContent", props.model())
                    .header("x-goog-api-key", props.apiKey())
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(body)
                    .retrieve()
                    .body(String.class);
            return GeminiWireCodec.parse(raw, json);
        } catch (RestClientResponseException ex) {
            throw new LlmException(GeminiWireCodec.mapHttpStatus(ex.getStatusCode().value()));
        } catch (RestClientException ex) {
            throw new LlmException(Code.UNAVAILABLE);
        }
    }
}
