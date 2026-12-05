package dev.a2a.agent.memory;

import java.util.Optional;

/**
 * Fallback EmbeddingClient when Gemini embeddings are disabled or another LLM provider is active.
 */
public class NoOpEmbeddingClient implements EmbeddingClient {

    private final MemoryProperties props;

    public NoOpEmbeddingClient(MemoryProperties props) {
        this.props = props;
    }

    @Override
    public String model() {
        return props.embedding().model();
    }

    @Override
    public int dimensions() {
        return props.embedding().dimensions();
    }

    @Override
    public Optional<float[]> embedQuery(String text) {
        return Optional.empty();
    }

    @Override
    public Optional<float[]> embedDocument(String text) {
        return Optional.empty();
    }
}
