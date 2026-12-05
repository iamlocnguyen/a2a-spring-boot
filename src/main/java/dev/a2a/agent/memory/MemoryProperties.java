package dev.a2a.agent.memory;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.ConstructorBinding;

/**
 * Configuration for automatic memory extraction and semantic retrieval.
 */
@ConfigurationProperties("app.agent.memory")
public record MemoryProperties(
        boolean autoExtract,
        boolean asyncExtract,
        int maxFactsPerTurn,
        int maxRetrieved,
        int maxContextChars,
        int candidateLimit,
        double minSemanticScore,
        double minLexicalScore,
        Embedding embedding
) {

    public record Embedding(
            boolean enabled,
            String model,
            int dimensions
    ) {
        @ConstructorBinding
        public Embedding {
            if (model == null || model.isBlank()) {
                model = "gemini-embedding-2";
            }
            if (dimensions <= 0 || dimensions > 3072) {
                dimensions = 768;
            }
        }
    }

    @ConstructorBinding
    public MemoryProperties {
        if (maxFactsPerTurn <= 0 || maxFactsPerTurn > 10) {
            maxFactsPerTurn = 3;
        }
        if (maxRetrieved <= 0 || maxRetrieved > 20) {
            maxRetrieved = 6;
        }
        if (maxContextChars <= 0 || maxContextChars > 8000) {
            maxContextChars = 1500;
        }
        if (candidateLimit <= 0 || candidateLimit > 5000) {
            candidateLimit = 2000;
        }
        if (minSemanticScore <= 0.0 || minSemanticScore > 1.0) {
            minSemanticScore = 0.40;
        }
        if (minLexicalScore <= 0.0 || minLexicalScore > 1.0) {
            minLexicalScore = 0.20;
        }
        if (embedding == null) {
            embedding = new Embedding(true, "gemini-embedding-2", 768);
        }
    }

    public static MemoryProperties defaults() {
        return new MemoryProperties(
                true,
                false,
                3,
                6,
                1500,
                2000,
                0.40,
                0.20,
                new Embedding(true, "gemini-embedding-2", 768)
        );
    }
}
