package dev.a2a.agent.peer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import dev.a2a.agent.a2a.client.OutboundA2aClient;
import dev.a2a.agent.a2a.client.PeerUrlPolicy;
import dev.a2a.agent.peer.PeerAgentDtos.CreatePeerRequest;
import dev.a2a.agent.peer.PeerAgentDtos.UpdatePeerRequest;
import dev.a2a.common.BadRequestException;
import dev.a2a.common.ConflictException;
import java.net.InetAddress;
import java.time.Clock;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionOperations;
import tools.jackson.databind.json.JsonMapper;

class PeerCatalogSeederTest {

    @Test
    void seederInsertsCuratedPeersIdempotentlyWithZeroOutboundCalls() {
        PeerAgentRepository repo = mock(PeerAgentRepository.class);
        PeerUrlPolicy urlPolicy = new PeerUrlPolicy(null, host ->
                new InetAddress[]{InetAddress.getByAddress(host, new byte[]{93, (byte) 184, (byte) 216, 34})});
        PeerTokenCipher cipher = new PeerTokenCipher(Base64.getEncoder().encodeToString(new byte[32]));
        OutboundA2aClient outboundClient = mock(OutboundA2aClient.class);

        List<PeerAgent> saved = new ArrayList<>();
        when(repo.existsByNameIgnoreCase(any())).thenAnswer(inv -> {
            String name = inv.getArgument(0);
            return saved.stream().anyMatch(p -> p.getName().equalsIgnoreCase(name));
        });
        when(repo.existsByBaseUrlIgnoreCase(any())).thenAnswer(inv -> {
            String url = inv.getArgument(0);
            return saved.stream().anyMatch(p -> p.getBaseUrl().equalsIgnoreCase(url));
        });
        when(repo.save(any())).thenAnswer(inv -> {
            PeerAgent p = inv.getArgument(0);
            saved.add(p);
            return p;
        });

        PeerAgentService service = new PeerAgentService(
                repo, urlPolicy, cipher, outboundClient, JsonMapper.builder().build(),
                Clock.systemUTC(), TransactionOperations.withoutTransaction(), "http://localhost:8080"
        );
        PeerCatalogSeeder seeder = new PeerCatalogSeeder(repo, service);

        int firstRun = seeder.seedCuratedPeers();
        int secondRun = seeder.seedCuratedPeers();

        assertThat(firstRun).isEqualTo(PeerCatalogSeeder.CURATED_PEERS.size());
        assertThat(secondRun).isZero();
        assertThat(saved).hasSize(PeerCatalogSeeder.CURATED_PEERS.size());
        assertThat(saved).allSatisfy(p -> {
            assertThat(p.isEnabled()).isTrue();
            assertThat(p.getStatus()).isEqualTo(PeerStatus.NEVER_SYNCED);
        });
        verifyNoInteractions(outboundClient);
    }

    @Test
    void createAndUpdateRejectInvalidCategoryTagsAndStaleVersionWithoutSideEffects() {
        PeerAgentRepository repo = mock(PeerAgentRepository.class);
        PeerUrlPolicy urlPolicy = new PeerUrlPolicy(null, host ->
                new InetAddress[]{InetAddress.getByAddress(host, new byte[]{93, (byte) 184, (byte) 216, 34})});
        PeerTokenCipher cipher = new PeerTokenCipher(Base64.getEncoder().encodeToString(new byte[32]));
        OutboundA2aClient outboundClient = mock(OutboundA2aClient.class);
        PeerAgentService service = new PeerAgentService(
                repo, urlPolicy, cipher, outboundClient, JsonMapper.builder().build(),
                Clock.systemUTC(), TransactionOperations.withoutTransaction(), "http://localhost:8080"
        );

        assertThatThrownBy(() -> service.create(new CreatePeerRequest(
                "BadCat", "https://example.com", null, true, "HACKING", List.of("ok"))))
                .isInstanceOf(BadRequestException.class)
                .hasMessageContaining("Invalid peer category");

        assertThatThrownBy(() -> service.create(new CreatePeerRequest(
                "BadTag", "https://example.com", null, true, "learning", List.of("bad tag!"))))
                .isInstanceOf(BadRequestException.class)
                .hasMessageContaining("Invalid peer tag");

        List<String> elevenTags = List.of("t1", "t2", "t3", "t4", "t5", "t6", "t7", "t8", "t9", "t10", "t11");
        assertThatThrownBy(() -> service.create(new CreatePeerRequest(
                "TooManyTags", "https://example.com", null, true, "learning", elevenTags)))
                .isInstanceOf(BadRequestException.class)
                .hasMessageContaining("At most 10 tags");

        verify(repo, never()).save(any());

        UUID id = UUID.randomUUID();
        PeerAgent existing = new PeerAgent(id, "Existing", "https://example.com", true);
        when(repo.findById(id)).thenReturn(Optional.of(existing));

        // existing.getVersion() is null, request passes 5L -> ConflictException
        assertThatThrownBy(() -> service.update(id, new UpdatePeerRequest(
                5L, "Existing", "https://example.com", null, false, true, "learning", List.of("study"))))
                .isInstanceOf(ConflictException.class);
        verify(repo, never()).save(any());
    }
}
