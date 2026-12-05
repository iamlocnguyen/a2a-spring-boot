package dev.a2a.agent.memory;

import java.util.Optional;

/**
 * Provider-neutral text embedding client with graceful degradation when unconfigured or unreachable.
 */
public interface EmbeddingClient {

    String model();

    int dimensions();

    Optional<float[]> embedQuery(String text);

    Optional<float[]> embedDocument(String text);
}
