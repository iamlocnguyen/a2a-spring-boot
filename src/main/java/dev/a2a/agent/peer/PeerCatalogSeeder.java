package dev.a2a.agent.peer;

import dev.a2a.agent.peer.PeerAgentDtos.CreatePeerRequest;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * Optional, idempotent startup seeder for curated public A2A peer agents.
 * Strictly insert-only with zero outbound HTTP/DNS calls at startup: peers start as NEVER_SYNCED
 * until the user explicitly triggers discovery (Refresh).
 */
@Component
@ConditionalOnProperty(name = "app.a2a.seed-peers.enabled", havingValue = "true")
public class PeerCatalogSeeder implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(PeerCatalogSeeder.class);

    public record SeedPeerSpec(
            String name,
            String baseUrl,
            PeerCategory category,
            List<String> tags
    ) {}

    public static final List<SeedPeerSpec> CURATED_PEERS = List.of(
            new SeedPeerSpec(
                    "Lin Says",
                    "https://linsays.com",
                    PeerCategory.LEARNING,
                    List.of("english", "speaking", "language", "study", "luyen-noi")
            ),
            new SeedPeerSpec(
                    "Candlefish",
                    "https://candlefish.ai",
                    PeerCategory.RESEARCH,
                    List.of("company-facts", "engineering", "research", "a2a-v1")
            ),
            new SeedPeerSpec(
                    "Anansi Haven",
                    "https://anansi-haven.vercel.app",
                    PeerCategory.DEVELOPER_TOOLS,
                    List.of("utilities", "tools", "json-schema", "mcp", "converter")
            ),
            new SeedPeerSpec(
                    "Agent Phonebook",
                    "https://directory.banksyai.com",
                    PeerCategory.DIRECTORY,
                    List.of("directory", "agents", "discovery", "search")
            )
    );

    private final PeerAgentRepository repository;
    private final PeerAgentService peerService;

    public PeerCatalogSeeder(PeerAgentRepository repository, PeerAgentService peerService) {
        this.repository = repository;
        this.peerService = peerService;
    }

    @Override
    public void run(ApplicationArguments args) {
        seedCuratedPeers();
    }

    public int seedCuratedPeers() {
        int inserted = 0;
        for (SeedPeerSpec spec : CURATED_PEERS) {
            if (repository.existsByNameIgnoreCase(spec.name())
                    || repository.existsByBaseUrlIgnoreCase(spec.baseUrl())) {
                continue;
            }
            peerService.create(new CreatePeerRequest(
                    spec.name(),
                    spec.baseUrl(),
                    null,
                    true,
                    spec.category().slug(),
                    spec.tags()
            ));
            inserted++;
        }
        if (inserted > 0) {
            log.info("Seeded {} curated public A2A peer(s) into PostgreSQL (NEVER_SYNCED; refresh to discover).", inserted);
        }
        return inserted;
    }
}
