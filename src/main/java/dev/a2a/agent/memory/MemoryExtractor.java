package dev.a2a.agent.memory;

import java.util.List;

/**
 * Extracts structured personal memory candidates strictly from a single user turn.
 */
public interface MemoryExtractor {

    record MemoryCandidate(
            String category,
            String subjectKey,
            String content,
            String evidence
    ) {}

    List<MemoryCandidate> extract(String userMessage);
}
