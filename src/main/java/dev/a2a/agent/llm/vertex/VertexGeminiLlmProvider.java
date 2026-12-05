package dev.a2a.agent.llm.vertex;

import dev.a2a.agent.llm.LlmException;
import dev.a2a.agent.llm.LlmException.Code;
import dev.a2a.agent.llm.LlmMessage;
import dev.a2a.agent.llm.LlmProvider;
import dev.a2a.agent.llm.LlmReply;
import dev.a2a.agent.llm.gemini.GeminiWireCodec;
import dev.a2a.agent.tool.ToolDefinition;
import java.net.http.HttpClient;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;
import tools.jackson.databind.json.JsonMapper;

/**
 * Vertex AI tuned Gemini endpoint implementation of LlmProvider.
 * Fails fast on startup if app.llm.provider=vertex is selected with incomplete GCP coordinates.
 */
@Component
@EnableConfigurationProperties(VertexGeminiProperties.class)
@ConditionalOnProperty(name = "app.llm.provider", havingValue = "vertex")
public class VertexGeminiLlmProvider implements LlmProvider {

    private final RestClient client;
    private final VertexGeminiProperties props;
    private final VertexTokenProvider tokenProvider;
    private final JsonMapper json;

    @Autowired
    public VertexGeminiLlmProvider(
            RestClient.Builder builder,
            VertexGeminiProperties props,
            JsonMapper json,
            Clock clock
    ) {
        props.validateForActiveProvider();
        HttpClient httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(5))
                .followRedirects(HttpClient.Redirect.NEVER)
                .build();
        JdkClientHttpRequestFactory requestFactory = new JdkClientHttpRequestFactory(httpClient);
        requestFactory.setReadTimeout(Duration.ofSeconds(30));

        this.props = props;
        this.json = json;
        this.client = builder
                .baseUrl(props.baseUri().toString())
                .requestFactory(requestFactory)
                .build();
        RestClient oauthClient = RestClient.builder()
                .requestFactory(requestFactory)
                .build();
        this.tokenProvider = new VertexTokenProvider(props, oauthClient, json, clock);
    }

    public VertexGeminiLlmProvider(
            RestClient client,
            VertexGeminiProperties props,
            VertexTokenProvider tokenProvider,
            JsonMapper json
    ) {
        props.validateForActiveProvider();
        this.client = client;
        this.props = props;
        this.tokenProvider = tokenProvider;
        this.json = json;
    }

    @Override
    public LlmReply generate(String systemPrompt, List<LlmMessage> messages, List<ToolDefinition> tools) {
        String token = tokenProvider.getBearerToken();
        String body = json.writeValueAsString(GeminiWireCodec.toRequest(systemPrompt, messages, tools, json));
        try {
            String raw = client.post()
                    .uri("/v1/projects/{project}/locations/{location}/endpoints/{endpoint}:generateContent",
                            props.projectId(), props.location(), props.endpointId())
                    .header("Authorization", "Bearer " + token)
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
