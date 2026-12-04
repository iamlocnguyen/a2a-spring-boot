package dev.a2a.agent.store;

import dev.a2a.common.BadRequestException;
import dev.a2a.common.NotFoundException;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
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

    public MemoryService(AgentMemoryRepository repository) {
        this.repository = repository;
    }

    public record MemoryView(UUID id, String category, String content, Instant createdAt, Instant updatedAt) {
        public static MemoryView from(AgentMemory m) {
            return new MemoryView(m.getId(), m.getCategory(), m.getContent(), m.getCreatedAt(), m.getUpdatedAt());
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
        AgentMemory saved = repository.save(new AgentMemory(normalizedCategory, normalizedContent));
        return MemoryView.from(saved);
    }

    @Transactional
    public void delete(UUID id) {
        if (id == null) {
            throw new BadRequestException("Memory ID is required.");
        }
        AgentMemory memory = repository.findById(id)
                .orElseThrow(() -> new NotFoundException("Memory not found: " + id));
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
