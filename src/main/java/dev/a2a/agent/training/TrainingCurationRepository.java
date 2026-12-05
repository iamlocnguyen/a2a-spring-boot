package dev.a2a.agent.training;

import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface TrainingCurationRepository extends JpaRepository<TrainingCuration, UUID> {

    List<TrainingCuration> findAllByOrderByApprovedAtAscConversationIdAsc();
}
