package dev.a2a.agent.store;

import org.springframework.data.jpa.repository.JpaRepository;

public interface MemorySuppressionRepository extends JpaRepository<MemorySuppression, String> {
}
