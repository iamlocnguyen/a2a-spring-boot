package dev.a2a.agent.store;

import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface MemoryEmbeddingRepository extends JpaRepository<MemoryEmbedding, UUID> {

    List<MemoryEmbedding> findByMemoryIdInAndModelAndDimensions(
            Collection<UUID> memoryIds,
            String model,
            int dimensions
    );
}
