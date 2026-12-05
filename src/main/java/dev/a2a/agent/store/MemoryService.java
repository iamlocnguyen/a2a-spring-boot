package dev.a2a.agent.store;

import dev.a2a.agent.memory.EmbeddingClient;
import dev.a2a.agent.memory.VectorCodec;
import dev.a2a.common.BadRequestException;
import dev.a2a.common.NotFoundException;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Manages personal long-term memories used by the agent across sessions.
 */
@Service
public class MemoryService {

    static final int MAX_CATEGORY_LENGTH = 64;
    static final int MAX_CONTENT_LENGTH = 2000;

    private final AgentMemoryRepository repository;
    private final MemoryEmbeddingRepository embeddingRepository;
    private final MemorySuppressionRepository suppressionRepository;
    private final EmbeddingClient embeddingClient;

    public MemoryService(AgentMemoryRepository repository) {
        this(repository, null, null, null);
    }

    @Autowired
    public MemoryService(
            AgentMemoryRepository repository,
            MemoryEmbeddingRepository embeddingRepository,
            MemorySuppressionRepository suppressionRepository,
            EmbeddingClient embeddingClient
    ) {
        this.repository = repository;
        this.embeddingRepository = embeddingRepository;
        this.suppressionRepository = suppressionRepository;
        this.embeddingClient = embeddingClient;
    }

    public record MemoryView(
            UUID id,
            String category,
            String content,
            String source,
            Instant createdAt,
            Instant updatedAt
    ) {
        public MemoryView(UUID id, String category, String content, Instant createdAt, Instant updatedAt) {
            this(id, category, content, AgentMemory.SOURCE_MANUAL, createdAt, updatedAt);
        }

        public static MemoryView from(AgentMemory m) {
            return new MemoryView(
                    m.getId(),
                    m.getCategory(),
                    m.getContent(),
                    m.getSource(),
                    m.getCreatedAt(),
                    m.getUpdatedAt()
            );
        }
    }

    @Transactional(readOnly = true)
    public List<MemoryView> listRecent() {
        return repository.findTop50ByOrderByUpdatedAtDesc().stream()
                .map(MemoryView::from)
                .toList();
    }

    @Transactional(readOnly = true)
    public List<MemoryView> search(String query) {
        if (query == null || query.trim().isEmpty()) {
            return listRecent();
        }
        String escaped = escapeLike(query.trim());
        return repository.searchEscaped(escaped).stream()
                .map(MemoryView::from)
                .toList();
    }

    @Transactional
    public MemoryView save(String category, String content) {
        String normalizedContent = normalizeContent(content);
        String normalizedCategory = normalizeCategory(category);
        String contentHash = VectorCodec.sha256Hex(normalizedContent);

        if (suppressionRepository != null && suppressionRepository.existsById(contentHash)) {
            suppressionRepository.deleteById(contentHash);
        }

        AgentMemory saved = repository.save(new AgentMemory(
                normalizedCategory,
                normalizedContent,
                AgentMemory.SOURCE_MANUAL,
                null,
                contentHash
        ));

        if (embeddingClient != null && embeddingRepository != null && saved.getId() != null) {
            Optional<float[]> vec = embeddingClient.embedDocument(normalizedContent);
            vec.ifPresent(floats -> embeddingRepository.save(new MemoryEmbedding(
                    saved.getId(),
                    embeddingClient.model(),
                    embeddingClient.dimensions(),
                    contentHash,
                    VectorCodec.encode(floats)
            )));
        }

        return MemoryView.from(saved);
    }

    @Transactional
    public void delete(UUID id) {
        if (id == null) {
            throw new BadRequestException("Memory ID is required.");
        }
        AgentMemory memory = repository.findById(id)
                .orElseThrow(() -> new NotFoundException("Memory not found: " + id));
        String contentHash = memory.getContentHash() != null
                ? memory.getContentHash()
                : VectorCodec.sha256Hex(memory.getContent());

        if (embeddingRepository != null) {
            embeddingRepository.deleteById(id);
        }
        if (suppressionRepository != null && contentHash != null && !suppressionRepository.existsById(contentHash)) {
            suppressionRepository.save(new MemorySuppression(contentHash, memory.getSubjectKey()));
        }
        repository.delete(memory);
    }

    private String normalizeCategory(String rawCategory) {
        if (rawCategory == null || rawCategory.trim().isEmpty()) {
            return "general";
        }
        String trimmed = rawCategory.trim();
        if (trimmed.length() > MAX_CATEGORY_LENGTH) {
            throw new BadRequestException("Category must not exceed " + MAX_CATEGORY_LENGTH + " characters.");
        }
        return trimmed;
    }

    private String normalizeContent(String rawContent) {
        if (rawContent == null || rawContent.trim().isEmpty()) {
            throw new BadRequestException("Memory content is required.");
        }
        String trimmed = rawContent.trim();
        if (trimmed.length() > MAX_CONTENT_LENGTH) {
            throw new BadRequestException("Memory content must not exceed " + MAX_CONTENT_LENGTH + " characters.");
        }
        return trimmed;
    }

    private String escapeLike(String input) {
        return input
                .replace("\\", "\\\\")
                .replace("%", "\\%")
                .replace("_", "\\_");
    }
}
