package dev.a2a.repository;

import dev.a2a.entity.PeerAgent;
import dev.a2a.entity.PeerStatus;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/**
 * Spring Data JPA repository for {@link PeerAgent} records.
 */
public interface PeerAgentRepository extends JpaRepository<PeerAgent, UUID> {

    List<PeerAgent> findAllByOrderByUpdatedAtDescIdDesc();

    List<PeerAgent> findByEnabledTrueOrderByNameAscIdAsc();

    boolean existsByBaseUrl(String baseUrl);

    boolean existsByBaseUrlAndIdNot(String baseUrl, UUID id);

    /**
     * Atomically updates peer call telemetry ({@code lastStatus}, {@code lastError}, {@code updatedAt})
     * without optimistic-lock version collisions during concurrent outbound {@code /ask} calls.
     */
    @Modifying
    @Query("update PeerAgent p set p.lastStatus = :status, p.lastError = :error, p.updatedAt = :now where p.id = :id")
    int updateCallStatus(
            @Param("id") UUID id,
            @Param("status") PeerStatus status,
            @Param("error") String error,
            @Param("now") Instant now);
}
