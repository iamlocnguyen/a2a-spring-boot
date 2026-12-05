package dev.a2a.e2e;

import dev.a2a.agent.memory.EmbeddingClient;
import dev.a2a.agent.memory.MemoryProperties;
import dev.a2a.agent.memory.VectorCodec;
import java.util.Optional;
import org.springframework.context.annotation.Primary;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/**
 * Deterministic local embedding client active ONLY under @Profile("e2e")
 * so cosine similarity and bytea persistence run deterministically without network calls.
 */
@Component
@Primary
@Profile("e2e")
public class StubEmbeddingClient implements EmbeddingClient {

    private static final int DIMS = 8;
    private final MemoryProperties props;

    public StubEmbeddingClient(MemoryProperties props) {
        this.props = props;
    }

    @Override
    public String model() {
        return props.embedding().model();
    }

    @Override
    public int dimensions() {
        return DIMS;
    }

    @Override
    public Optional<float[]> embedQuery(String text) {
        return embed(text);
    }

    @Override
    public Optional<float[]> embedDocument(String text) {
        return embed(text);
    }

    private Optional<float[]> embed(String raw) {
        if (raw == null || raw.isBlank()) {
            return Optional.empty();
        }
        String norm = VectorCodec.normalizeText(raw);
        float[] vec = new float[DIMS];
        for (String token : norm.split("[^\\p{L}\\p{N}]+")) {
            if (token.length() >= 2) {
                int bucket = Math.floorMod(token.hashCode(), DIMS);
                vec[bucket] += 1.0f;
            }
        }
        return Optional.of(VectorCodec.l2Normalize(vec));
    }
}
