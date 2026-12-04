package dev.a2a.agent.peer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import dev.a2a.agent.a2a.client.OutboundA2aClient;
import dev.a2a.agent.a2a.client.OutboundA2aProperties;
import dev.a2a.agent.a2a.client.PeerCallException;
import dev.a2a.agent.a2a.client.PeerCallException.Code;
import dev.a2a.agent.a2a.client.PeerCard;
import dev.a2a.agent.a2a.client.PeerCard.PeerSkill;
import dev.a2a.agent.a2a.client.PeerUrlPolicy;
import dev.a2a.agent.peer.PeerAgentDtos.CreatePeerRequest;
import dev.a2a.agent.peer.PeerAgentDtos.PeerAgentView;
import dev.a2a.agent.peer.PeerAgentDtos.UpdatePeerRequest;
import dev.a2a.common.BadRequestException;
import dev.a2a.common.ConflictException;
import java.net.InetAddress;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.support.TransactionOperations;
import tools.jackson.databind.json.JsonMapper;

class PeerAgentServiceTest {

    private static final String TEST_KEY = Base64.getEncoder()
            .encodeToString("0123456789abcdef0123456789abcdef".getBytes(StandardCharsets.UTF_8));

    private PeerAgentRepository repository;
    private OutboundA2aClient client;
    private PeerAgentService service;

    @BeforeEach
    void setUp() {
        repository = mock(PeerAgentRepository.class);
        client = mock(OutboundA2aClient.class);
        OutboundA2aProperties props = new OutboundA2aProperties(
                true, List.of(), Duration.ofSeconds(3), Duration.ofSeconds(10), 262144, 524288, 12000, 50
        );
        PeerUrlPolicy urlPolicy = new PeerUrlPolicy(props, host -> new InetAddress[]{InetAddress.getByName("93.184.216.34")});
        service = new PeerAgentService(
                repository,
                urlPolicy,
                new PeerTokenCipher(TEST_KEY),
                client,
                JsonMapper.builder().build(),
                Clock.fixed(Instant.parse("2026-12-04T12:00:00Z"), ZoneOffset.UTC),
                TransactionOperations.withoutTransaction(),
                "http://localhost:8080"
        );
    }

    @Test
    void create_normalizesUrlEncryptsTokenAndRejectsDuplicateName() {
        when(repository.existsByNameIgnoreCase("Weather")).thenReturn(false);
        when(repository.save(any(PeerAgent.class))).thenAnswer(inv -> {
            PeerAgent p = inv.getArgument(0);
            ReflectionTestUtils.setField(p, "version", 0L);
            return p;
        });

        PeerAgentView view = service.create(new CreatePeerRequest(" Weather ", "https://weather.example.com/", "tok-1", true));
        assertThat(view.name()).isEqualTo("Weather");
        assertThat(view.baseUrl()).isEqualTo("https://weather.example.com");
        assertThat(view.hasToken()).isTrue();
        assertThat(view.status()).isEqualTo(PeerStatus.NEVER_SYNCED);

        when(repository.existsByNameIgnoreCase("Weather")).thenReturn(true);
        assertThatThrownBy(() -> service.create(new CreatePeerRequest("Weather", "https://other.example.com", null, true)))
                .isInstanceOf(ConflictException.class);
    }

    @Test
    void update_requiresTokenReentryOnOriginChangeAndClearsCardOnBaseUrlChange() {
        UUID id = UUID.randomUUID();
        PeerAgent existing = new PeerAgent(id, "Weather", "https://a.example.com", true);
        ReflectionTestUtils.setField(existing, "version", 1L);
        existing.setTokenCiphertext("v1:dummy");
        existing.setCardJson("{\"name\":\"A\"}");
        existing.setRpcUrl("https://a.example.com/a2a");
        existing.setStatus(PeerStatus.READY);

        when(repository.findById(id)).thenReturn(Optional.of(existing));
        when(repository.existsByNameIgnoreCaseAndIdNot("Weather", id)).thenReturn(false);

        assertThatThrownBy(() -> service.update(id, new UpdatePeerRequest(
                1L, "Weather", "https://b.example.com", null, false, true)))
                .isInstanceOf(BadRequestException.class);

        assertThatThrownBy(() -> service.update(id, new UpdatePeerRequest(
                0L, "Weather", "https://a.example.com", null, false, true)))
                .isInstanceOf(ConflictException.class);

        when(repository.save(any(PeerAgent.class))).thenAnswer(inv -> inv.getArgument(0));
        PeerAgentView updated = service.update(id, new UpdatePeerRequest(
                1L, "Weather", "https://b.example.com", null, true, true));
        assertThat(updated.hasToken()).isFalse();
        assertThat(updated.status()).isEqualTo(PeerStatus.NEVER_SYNCED);
        assertThat(updated.rpcUrl()).isNull();
    }

    @Test
    void refresh_preservesCachedCardOnErrorAndRejectsConcurrentVersionChange() {
        UUID id = UUID.randomUUID();
        PeerAgent existing = new PeerAgent(id, "Weather", "https://a.example.com", true);
        ReflectionTestUtils.setField(existing, "version", 1L);
        existing.setCardJson("{\"name\":\"Cached\",\"skills\":[]}");
        existing.setRpcUrl("https://a.example.com/a2a");
        existing.setProtocolVersion("0.3");
        existing.setStatus(PeerStatus.READY);

        when(repository.findById(id)).thenReturn(Optional.of(existing));
        when(repository.save(any(PeerAgent.class))).thenAnswer(inv -> inv.getArgument(0));
        when(client.discover("https://a.example.com", null))
                .thenThrow(new PeerCallException(Code.TIMEOUT, "Peer timed out."));

        assertThatThrownBy(() -> service.refresh(id))
                .isInstanceOf(PeerCallException.class)
                .extracting(e -> ((PeerCallException) e).code())
                .isEqualTo(Code.TIMEOUT);
        assertThat(existing.getStatus()).isEqualTo(PeerStatus.ERROR);
        assertThat(existing.getLastErrorCode()).isEqualTo("TIMEOUT");
        assertThat(existing.getCardJson()).isEqualTo("{\"name\":\"Cached\",\"skills\":[]}");

        // Concurrent modification between snapshot read and save throws ConflictException
        PeerAgent modified = new PeerAgent(id, "Weather", "https://a.example.com", true);
        ReflectionTestUtils.setField(modified, "version", 2L);
        when(repository.findById(id)).thenReturn(Optional.of(existing)).thenReturn(Optional.of(modified));
        doReturn(new PeerCard(
                "New", "Desc", "1.0", "https://a.example.com/rpc",
                List.of(new PeerSkill("s1", "S1", "D1", List.of())), "{\"name\":\"New\"}"
        )).when(client).discover("https://a.example.com", null);

        assertThatThrownBy(() -> service.refresh(id))
                .isInstanceOf(ConflictException.class);
        assertThat(modified.getCardJson()).isNull();
    }

    @Test
    void askPeer_rejectsDisabledOrUnsyncedPeersWithoutCallingHttpClient() {
        UUID id = UUID.randomUUID();
        PeerAgent disabled = new PeerAgent(id, "Off", "https://a.example.com", false);
        ReflectionTestUtils.setField(disabled, "version", 0L);
        when(repository.findById(id)).thenReturn(Optional.of(disabled));

        assertThatThrownBy(() -> service.askPeer(id, "hi", null, Duration.ofSeconds(5)))
                .isInstanceOf(BadRequestException.class);

        disabled.setEnabled(true);
        assertThatThrownBy(() -> service.askPeer(id, "hi", null, Duration.ofSeconds(5)))
                .isInstanceOf(PeerCallException.class)
                .extracting(e -> ((PeerCallException) e).code())
                .isEqualTo(Code.INVALID_RESPONSE);

        verify(client, never()).sendMessage(any(), any(), any(), any(), any(), any(), any());
    }
}
