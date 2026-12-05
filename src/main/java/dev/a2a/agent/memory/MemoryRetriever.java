package dev.a2a.agent.memory;

import dev.a2a.agent.store.AgentMemory;
import dev.a2a.agent.store.AgentMemoryRepository;
import dev.a2a.agent.store.MemoryEmbedding;
import dev.a2a.agent.store.MemoryEmbeddingRepository;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

/**
 * Retrieves only top relevant personal memories using hybrid semantic + Vietnamese/English lexical + recency scoring,
 * degrading cleanly to lexical+recency when embeddings are unavailable.
 */
@Service
public class MemoryRetriever {

    public record RetrievedMemory(UUID id, String category, String content, double score) {}

    private record PromptMemoryEntry(String category, String source, String content) {}

    private final AgentMemoryRepository memoryRepository;
    private final MemoryEmbeddingRepository embeddingRepository;
    private final EmbeddingClient embeddingClient;
    private final MemoryProperties props;
    private final JsonMapper json;
    private final Clock clock;

    public MemoryRetriever(
            AgentMemoryRepository memoryRepository,
            MemoryEmbeddingRepository embeddingRepository,
            EmbeddingClient embeddingClient,
            MemoryProperties props,
            JsonMapper json,
            Clock clock
    ) {
        this.memoryRepository = memoryRepository;
        this.embeddingRepository = embeddingRepository;
        this.embeddingClient = embeddingClient;
        this.props = props;
        this.json = json;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public List<RetrievedMemory> retrieve(String query) {
        if (query == null || query.isBlank()) {
            return List.of();
        }
        List<AgentMemory> candidates = memoryRepository.findByOrderByUpdatedAtDesc(
                PageRequest.of(0, props.candidateLimit())
        );
        if (candidates.isEmpty()) {
            return List.of();
        }

        Optional<float[]> queryVectorOpt = embeddingClient.embedQuery(query);
        Map<UUID, MemoryEmbedding> embeddingsById = loadMatchingEmbeddings(candidates, queryVectorOpt.isPresent());
        Set<String> queryTokens = tokenize(query);
        Instant now = clock.instant();

        List<RetrievedMemory> scored = new ArrayList<>();
        for (AgentMemory memory : candidates) {
            double lexical = lexicalScore(queryTokens, memory.getCategory() + " " + memory.getContent());
            double recency = recencyScore(memory.getUpdatedAt(), now);

            double semantic = 0.0;
            boolean hasSemantic = false;
            if (queryVectorOpt.isPresent()) {
                MemoryEmbedding emb = embeddingsById.get(memory.getId());
                if (emb != null && (memory.getContentHash() == null
                        || memory.getContentHash().equals(emb.getContentHash()))) {
                    try {
                        float[] memVec = VectorCodec.decode(emb.getVectorBytes(), emb.getDimensions());
                        semantic = Math.max(0.0, VectorCodec.cosine(queryVectorOpt.get(), memVec));
                        hasSemantic = true;
                    } catch (IllegalStateException ignored) {
                        hasSemantic = false;
                    }
                }
            }

            if (hasSemantic) {
                if (semantic < props.minSemanticScore() && lexical < props.minLexicalScore()) {
                    continue;
                }
                double total = 0.70 * semantic + 0.20 * lexical + 0.10 * recency;
                scored.add(new RetrievedMemory(memory.getId(), memory.getCategory(), memory.getContent(), total));
            } else {
                if (lexical < props.minLexicalScore()) {
                    continue;
                }
                double total = 0.85 * lexical + 0.15 * recency;
                scored.add(new RetrievedMemory(memory.getId(), memory.getCategory(), memory.getContent(), total));
            }
        }

        scored.sort(Comparator.comparingDouble(RetrievedMemory::score).reversed());
        return scored.stream().limit(props.maxRetrieved()).toList();
    }

    @Transactional(readOnly = true)
    public String buildPromptContext(String query) {
        List<RetrievedMemory> items = retrieve(query);
        if (items.isEmpty()) {
            return "";
        }

        Map<UUID, String> sources = new HashMap<>();
        List<UUID> ids = items.stream().map(RetrievedMemory::id).toList();
        for (AgentMemory m : memoryRepository.findAllById(ids)) {
            sources.put(m.getId(), m.getSource());
        }

        List<PromptMemoryEntry> selected = new ArrayList<>();
        for (RetrievedMemory item : items) {
            PromptMemoryEntry entry = new PromptMemoryEntry(
                    item.category(),
                    sources.getOrDefault(item.id(), AgentMemory.SOURCE_MANUAL),
                    item.content()
            );
            selected.add(entry);
            String candidateJson = json.writeValueAsString(selected);
            if (candidateJson.length() > props.maxContextChars()) {
                selected.removeLast();
                break;
            }
        }
        return selected.isEmpty() ? "" : json.writeValueAsString(selected);
    }

    private Map<UUID, MemoryEmbedding> loadMatchingEmbeddings(List<AgentMemory> candidates, boolean needVectors) {
        if (!needVectors) {
            return Map.of();
        }
        List<UUID> ids = candidates.stream().map(AgentMemory::getId).toList();
        Map<UUID, MemoryEmbedding> map = new HashMap<>();
        for (MemoryEmbedding emb : embeddingRepository.findByMemoryIdInAndModelAndDimensions(
                ids,
                embeddingClient.model(),
                embeddingClient.dimensions()
        )) {
            map.put(emb.getMemoryId(), emb);
        }
        return map;
    }

    static Set<String> tokenize(String raw) {
        String normalized = VectorCodec.normalizeText(raw);
        if (normalized.isEmpty()) {
            return Set.of();
        }
        String[] parts = normalized.split("[^\\p{L}\\p{N}]+");
        Set<String> tokens = new LinkedHashSet<>();
        for (String part : parts) {
            if (part.length() >= 2) {
                tokens.add(part);
            }
        }
        return tokens;
    }

    static double lexicalScore(Set<String> queryTokens, String targetText) {
        if (queryTokens.isEmpty() || targetText == null || targetText.isBlank()) {
            return 0.0;
        }
        Set<String> docTokens = tokenize(targetText);
        if (docTokens.isEmpty()) {
            return 0.0;
        }
        int hits = 0;
        for (String token : queryTokens) {
            if (docTokens.contains(token)) {
                hits++;
            }
        }
        return (double) hits / queryTokens.size();
    }

    static double recencyScore(Instant updatedAt, Instant now) {
        if (updatedAt == null || now == null) {
            return 0.0;
        }
        long ageDays = Math.max(0L, Duration.between(updatedAt, now).toDays());
        return 1.0 / (1.0 + (ageDays / 30.0));
    }
}
