package dev.a2a.agent.memory;

import dev.a2a.agent.llm.gemini.GeminiProperties;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * Gemini REST API embedding client supporting gemini-embedding-2 and gemini-embedding-001.
 * Returns Optional.empty() when disabled, unconfigured, or on transient API failure so callers degrade cleanly.
 */
@Component
@EnableConfigurationProperties(MemoryProperties.class)
@ConditionalOnProperty(name = "app.llm.provider", havingValue = "gemini", matchIfMissing = true)
public class GeminiEmbeddingClient implements EmbeddingClient {

    private static final Logger log = LoggerFactory.getLogger(GeminiEmbeddingClient.class);

    private final RestClient client;
    private final GeminiProperties geminiProps;
    private final MemoryProperties memoryProps;
    private final JsonMapper json;

    public GeminiEmbeddingClient(
            @Qualifier("geminiRestClient") RestClient client,
            GeminiProperties geminiProps,
            MemoryProperties memoryProps,
            JsonMapper json
    ) {
        this.client = client;
        this.geminiProps = geminiProps;
        this.memoryProps = memoryProps;
        this.json = json;
    }

    @Override
    public String model() {
        return memoryProps.embedding().model();
    }

    @Override
    public int dimensions() {
        return memoryProps.embedding().dimensions();
    }

    @Override
    public Optional<float[]> embedQuery(String text) {
        return embed(text, true);
    }

    @Override
    public Optional<float[]> embedDocument(String text) {
        return embed(text, false);
    }

    private Optional<float[]> embed(String rawText, boolean isQuery) {
        if (!memoryProps.embedding().enabled()
                || geminiProps.apiKey() == null
                || geminiProps.apiKey().isBlank()
                || rawText == null
                || rawText.isBlank()) {
            return Optional.empty();
        }

        String modelName = model();
        int dims = dimensions();
        boolean isEmbedding2 = modelName.contains("embedding-2");
        String formattedText = formatText(rawText.trim(), isQuery, isEmbedding2);

        ObjectNode body = json.createObjectNode();
        body.put("model", "models/" + modelName);
        body.putObject("content")
                .putArray("parts")
                .addObject()
                .put("text", formattedText);
        if (!isEmbedding2) {
            body.put("taskType", isQuery ? "RETRIEVAL_QUERY" : "RETRIEVAL_DOCUMENT");
        }
        body.put("outputDimensionality", dims);

        try {
            String rawResponse = client.post()
                    .uri("/v1beta/models/{model}:embedContent", modelName)
                    .header("x-goog-api-key", geminiProps.apiKey())
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(json.writeValueAsString(body))
                    .retrieve()
                    .body(String.class);
            return parseEmbedding(rawResponse, dims, !isEmbedding2 && dims < 3072);
        } catch (RestClientException | JacksonException ex) {
            log.warn("Embedding request failed for model={} (falling back to lexical scoring): {}",
                    modelName, ex.getClass().getSimpleName());
            return Optional.empty();
        }
    }

    private String formatText(String text, boolean isQuery, boolean isEmbedding2) {
        if (!isEmbedding2) {
            return text;
        }
        return isQuery
                ? "task: search result | query: " + text
                : "title: none | text: " + text;
    }

    private Optional<float[]> parseEmbedding(String rawResponse, int expectedDims, boolean normalizeNeeded)
            throws JacksonException {
        if (rawResponse == null || rawResponse.isBlank()) {
            return Optional.empty();
        }
        JsonNode root = json.readTree(rawResponse);
        JsonNode values = root.path("embedding").path("values");
        if (!values.isArray() || values.size() != expectedDims) {
            return Optional.empty();
        }
        float[] vec = new float[expectedDims];
        for (int i = 0; i < expectedDims; i++) {
            double val = values.get(i).asDouble(Double.NaN);
            if (!Double.isFinite(val)) {
                return Optional.empty();
            }
            vec[i] = (float) val;
        }
        return Optional.of(normalizeNeeded ? VectorCodec.l2Normalize(vec) : vec);
    }
}
