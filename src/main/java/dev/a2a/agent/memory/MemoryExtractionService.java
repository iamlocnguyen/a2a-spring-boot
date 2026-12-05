package dev.a2a.agent.memory;

import dev.a2a.agent.memory.MemoryExtractor.MemoryCandidate;
import dev.a2a.agent.store.AgentMemory;
import dev.a2a.agent.store.AgentMemoryRepository;
import dev.a2a.agent.store.Conversation;
import dev.a2a.agent.store.ConversationRepository;
import dev.a2a.agent.store.MemoryEmbedding;
import dev.a2a.agent.store.MemoryEmbeddingRepository;
import dev.a2a.agent.store.MemorySuppressionRepository;
import dev.a2a.agent.tool.Channel;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionOperations;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Coordinates safe post-turn automatic memory extraction, deduplication, suppression checks,
 * and best-effort vector embedding persistence outside the agent tool-calling loop.
 */
@Service
@EnableConfigurationProperties(MemoryProperties.class)
public class MemoryExtractionService {

    private static final Logger log = LoggerFactory.getLogger(MemoryExtractionService.class);
    private static final double SEMANTIC_DUPLICATE_THRESHOLD = 0.92;

    private final MemoryProperties props;
    private final MemoryExtractor extractor;
    private final EmbeddingClient embeddingClient;
    private final AgentMemoryRepository memoryRepository;
    private final MemoryEmbeddingRepository embeddingRepository;
    private final MemorySuppressionRepository suppressionRepository;
    private final ConversationRepository conversationRepository;
    private final TransactionOperations tx;

    @Autowired
    public MemoryExtractionService(
            MemoryProperties props,
            MemoryExtractor extractor,
            EmbeddingClient embeddingClient,
            AgentMemoryRepository memoryRepository,
            MemoryEmbeddingRepository embeddingRepository,
            MemorySuppressionRepository suppressionRepository,
            ConversationRepository conversationRepository,
            PlatformTransactionManager txManager
    ) {
        this(
                props,
                extractor,
                embeddingClient,
                memoryRepository,
                embeddingRepository,
                suppressionRepository,
                conversationRepository,
                new TransactionTemplate(txManager)
        );
    }

    public MemoryExtractionService(
            MemoryProperties props,
            MemoryExtractor extractor,
            EmbeddingClient embeddingClient,
            AgentMemoryRepository memoryRepository,
            MemoryEmbeddingRepository embeddingRepository,
            MemorySuppressionRepository suppressionRepository,
            ConversationRepository conversationRepository,
            TransactionOperations tx
    ) {
        this.props = props;
        this.extractor = extractor;
        this.embeddingClient = embeddingClient;
        this.memoryRepository = memoryRepository;
        this.embeddingRepository = embeddingRepository;
        this.suppressionRepository = suppressionRepository;
        this.conversationRepository = conversationRepository;
        this.tx = tx;
    }

    /**
     * Extracts and persists validated personal facts from an untainted LOCAL_UI user turn.
     * Failures are isolated so chat responses never fail because of background learning.
     */
    public int extractAndStore(UUID conversationId, String userMessage) {
        if (!props.autoExtract() || conversationId == null || userMessage == null || userMessage.isBlank()) {
            return 0;
        }
        try {
            Conversation preCheck = conversationRepository.findById(conversationId).orElse(null);
            if (preCheck == null || preCheck.isTainted() || preCheck.getChannel() != Channel.LOCAL_UI) {
                return 0;
            }

            List<MemoryCandidate> candidates = extractor.extract(userMessage);
            if (candidates.isEmpty()) {
                return 0;
            }

            List<CandidateWithVector> prepared = new ArrayList<>();
            for (MemoryCandidate candidate : candidates) {
                String hash = VectorCodec.sha256Hex(candidate.content());
                Optional<float[]> vec = embeddingClient.embedDocument(candidate.content());
                prepared.add(new CandidateWithVector(candidate, hash, vec.orElse(null)));
            }

            Integer stored = tx.execute(status -> persistValidated(conversationId, prepared));
            return stored != null ? stored : 0;
        } catch (RuntimeException ex) {
            log.warn("Isolated memory extraction failed for conversationId={}: {}",
                    conversationId, ex.getClass().getSimpleName());
            return 0;
        }
    }

    private int persistValidated(UUID conversationId, List<CandidateWithVector> prepared) {
        Conversation conv = conversationRepository.findById(conversationId).orElse(null);
        if (conv == null || conv.isTainted() || conv.getChannel() != Channel.LOCAL_UI) {
            return 0;
        }

        int savedCount = 0;
        for (CandidateWithVector item : prepared) {
            if (suppressionRepository.existsById(item.contentHash())) {
                continue;
            }
            if (memoryRepository.existsByContentHash(item.contentHash())) {
                continue;
            }

            Optional<AgentMemory> bySubject = memoryRepository.findBySubjectKey(item.candidate().subjectKey());
            if (bySubject.isPresent()) {
                AgentMemory existing = bySubject.get();
                if (existing.isManual()) {
                    continue;
                }
                existing.updateAutoFact(item.candidate().category(), item.candidate().content(), item.contentHash());
                AgentMemory updated = memoryRepository.save(existing);
                upsertEmbedding(updated.getId(), item.contentHash(), item.vector());
                savedCount++;
                continue;
            }

            if (item.vector() != null && isSemanticDuplicate(item.vector())) {
                continue;
            }

            AgentMemory created = memoryRepository.save(new AgentMemory(
                    item.candidate().category(),
                    item.candidate().content(),
                    AgentMemory.SOURCE_AUTO,
                    item.candidate().subjectKey(),
                    item.contentHash()
            ));
            upsertEmbedding(created.getId(), item.contentHash(), item.vector());
            savedCount++;
        }
        return savedCount;
    }

    private boolean isSemanticDuplicate(float[] candidateVector) {
        List<AgentMemory> recent = memoryRepository.findByOrderByUpdatedAtDesc(PageRequest.of(0, 200));
        if (recent.isEmpty()) {
            return false;
        }
        List<UUID> ids = recent.stream().map(AgentMemory::getId).toList();
        List<MemoryEmbedding> embeddings = embeddingRepository.findByMemoryIdInAndModelAndDimensions(
                ids,
                embeddingClient.model(),
                embeddingClient.dimensions()
        );
        for (MemoryEmbedding emb : embeddings) {
            try {
                float[] existingVec = VectorCodec.decode(emb.getVectorBytes(), emb.getDimensions());
                if (VectorCodec.cosine(candidateVector, existingVec) >= SEMANTIC_DUPLICATE_THRESHOLD) {
                    return true;
                }
            } catch (IllegalStateException ignored) {
                // Skip corrupted vector rows
            }
        }
        return false;
    }

    private void upsertEmbedding(UUID memoryId, String contentHash, float[] vector) {
        if (vector == null || memoryId == null) {
            return;
        }
        byte[] bytes = VectorCodec.encode(vector);
        MemoryEmbedding emb = embeddingRepository.findById(memoryId)
                .map(existing -> {
                    existing.updateVector(embeddingClient.model(), embeddingClient.dimensions(), contentHash, bytes);
                    return existing;
                })
                .orElseGet(() -> new MemoryEmbedding(
                        memoryId,
                        embeddingClient.model(),
                        embeddingClient.dimensions(),
                        contentHash,
                        bytes
                ));
        embeddingRepository.save(emb);
    }

    private record CandidateWithVector(MemoryCandidate candidate, String contentHash, float[] vector) {}
}
