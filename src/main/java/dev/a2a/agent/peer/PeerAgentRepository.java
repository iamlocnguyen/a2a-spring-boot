package dev.a2a.agent.peer;

import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

/**
 * JPA repository for registered external A2A peer agents.
 */
public interface PeerAgentRepository extends JpaRepository<PeerAgent, UUID> {

    List<PeerAgent> findAllByOrderByNameAsc();

    List<PeerAgent> findByEnabledTrueOrderByNameAsc();

    List<PeerAgent> findTop200ByEnabledTrueAndStatusOrderByNameAsc(PeerStatus status);

    boolean existsByNameIgnoreCase(String name);

    boolean existsByBaseUrlIgnoreCase(String baseUrl);

    boolean existsByNameIgnoreCaseAndIdNot(String name, UUID id);
}
