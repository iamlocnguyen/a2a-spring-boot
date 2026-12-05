package dev.a2a.agent.store;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface AgentMemoryRepository extends JpaRepository<AgentMemory, UUID> {

    List<AgentMemory> findTop50ByOrderByUpdatedAtDesc();

    List<AgentMemory> findByOrderByUpdatedAtDesc(Pageable pageable);

    Optional<AgentMemory> findBySubjectKey(String subjectKey);

    boolean existsByContentHash(String contentHash);

    @Query("""
            SELECT m FROM AgentMemory m
            WHERE LOWER(m.content) LIKE LOWER(CONCAT('%', :pattern, '%')) ESCAPE '\\'
               OR LOWER(m.category) LIKE LOWER(CONCAT('%', :pattern, '%')) ESCAPE '\\'
            ORDER BY m.updatedAt DESC
            """)
    List<AgentMemory> searchEscaped(@Param("pattern") String escapedPattern);
}
