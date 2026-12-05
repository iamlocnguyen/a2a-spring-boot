package dev.a2a.e2e;

import dev.a2a.agent.store.AgentMemoryRepository;
import dev.a2a.agent.store.ConversationMessageRepository;
import dev.a2a.agent.store.ConversationRepository;
import dev.a2a.agent.store.MemoryEmbeddingRepository;
import dev.a2a.agent.store.MemorySuppressionRepository;
import dev.a2a.agent.peer.PeerAgentRepository;
import dev.a2a.agent.training.TrainingCurationRepository;
import dev.a2a.task.TaskRepository;
import java.util.Map;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Test-only E2E control endpoints exposed strictly under @Profile("e2e").
 */
@RestController
@RequestMapping("/api/e2e")
@Profile("e2e")
public class E2eInfoController {

    private final Environment env;
    private final TaskRepository taskRepo;
    private final PeerAgentRepository peerRepo;
    private final AgentMemoryRepository memoryRepo;
    private final MemoryEmbeddingRepository embeddingRepo;
    private final MemorySuppressionRepository suppressionRepo;
    private final TrainingCurationRepository curationRepo;
    private final ConversationMessageRepository msgRepo;
    private final ConversationRepository convRepo;
    private final DemoPeerServer demoPeerServer;

    public E2eInfoController(
            Environment env,
            TaskRepository taskRepo,
            PeerAgentRepository peerRepo,
            AgentMemoryRepository memoryRepo,
            MemoryEmbeddingRepository embeddingRepo,
            MemorySuppressionRepository suppressionRepo,
            TrainingCurationRepository curationRepo,
            ConversationMessageRepository msgRepo,
            ConversationRepository convRepo,
            @Autowired(required = false) DemoPeerServer demoPeerServer
    ) {
        this.env = env;
        this.taskRepo = taskRepo;
        this.peerRepo = peerRepo;
        this.memoryRepo = memoryRepo;
        this.embeddingRepo = embeddingRepo;
        this.suppressionRepo = suppressionRepo;
        this.curationRepo = curationRepo;
        this.msgRepo = msgRepo;
        this.convRepo = convRepo;
        this.demoPeerServer = demoPeerServer;
    }

    @GetMapping("/info")
    public Map<String, Object> info() {
        String dbUrl = env.getProperty("spring.datasource.url", "");
        String dbName = dbUrl.contains("/") ? dbUrl.substring(dbUrl.lastIndexOf('/') + 1) : "";
        return Map.of(
                "profile", "e2e",
                "provider", env.getProperty("app.llm.provider", "stub"),
                "database", dbName,
                "demoPeerUrl", demoPeerServer != null ? demoPeerServer.baseUrl() : ""
        );
    }

    @PostMapping("/reset")
    public Map<String, Object> reset() {
        curationRepo.deleteAll();
        msgRepo.deleteAll();
        convRepo.deleteAll();
        embeddingRepo.deleteAll();
        suppressionRepo.deleteAll();
        memoryRepo.deleteAll();
        peerRepo.deleteAll();
        taskRepo.deleteAll();
        return Map.of("reset", true);
    }
}
