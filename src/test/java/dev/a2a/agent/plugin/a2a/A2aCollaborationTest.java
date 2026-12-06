package dev.a2a.agent.plugin.a2a;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import dev.a2a.agent.a2a.client.PeerCallException;
import dev.a2a.agent.a2a.client.PeerCallException.Code;
import dev.a2a.agent.a2a.client.PeerReply;
import dev.a2a.agent.peer.PeerAgentDtos.PeerAgentView;
import dev.a2a.agent.peer.PeerAgentService;
import dev.a2a.agent.peer.PeerStatus;
import dev.a2a.agent.tool.Channel;
import dev.a2a.agent.tool.RunState;
import dev.a2a.agent.tool.ToolContext;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class A2aCollaborationTest {

    private static final Clock FIXED_CLOCK = Clock.fixed(Instant.parse("2026-12-06T00:00:00Z"), ZoneOffset.UTC);

    @Test
    void blocksPeerNotInAllowedPeerIdsWithoutCallingPeer() {
        PeerAgentService peerService = mock(PeerAgentService.class);
        UUID allowedId = UUID.randomUUID();
        UUID blockedId = UUID.randomUUID();
        when(peerService.getById(blockedId)).thenReturn(new PeerAgentView(
                blockedId, 0L, "BlockedPeer", "https://peer.example", null, null,
                PeerStatus.READY, true, false, null, null, null, null, null, List.of()
        ));

        AskPeerTool tool = new AskPeerTool(peerService, FIXED_CLOCK);
        RunState runState = new RunState(FIXED_CLOCK.instant().plusSeconds(30), 4, false, Set.of(allowedId));
        ToolContext ctx = new ToolContext(Channel.LOCAL_UI, UUID.randomUUID(), runState);

        @SuppressWarnings("unchecked")
        Map<String, Object> result = (Map<String, Object>) tool.execute(
                new AskPeerTool.Args(blockedId, "Check tasks", null),
                ctx
        );

        assertThat(result).containsEntry("ok", false).containsEntry("code", "PEER_NOT_ALLOWED");
        verify(peerService, never()).askPeer(any(), any(), any(), any());
        assertThat(runState.peerInteractions()).hasSize(1);
        assertThat(runState.peerInteractions().getFirst().errorCode()).isEqualTo("PEER_NOT_ALLOWED");
    }

    @Test
    void blocksOutboundSecretBeforeCallingPeer() {
        PeerAgentService peerService = mock(PeerAgentService.class);
        UUID peerId = UUID.randomUUID();

        AskPeerTool tool = new AskPeerTool(peerService, FIXED_CLOCK);
        RunState runState = new RunState(FIXED_CLOCK.instant().plusSeconds(30), 4, false, Set.of(peerId));
        ToolContext ctx = new ToolContext(Channel.LOCAL_UI, UUID.randomUUID(), runState);

        @SuppressWarnings("unchecked")
        Map<String, Object> result = (Map<String, Object>) tool.execute(
                new AskPeerTool.Args(peerId, "Use api_key=supersecretvalue123", null),
                ctx
        );

        assertThat(result).containsEntry("ok", false).containsEntry("code", "OUTBOUND_SECRET_BLOCKED");
        verify(peerService, never()).askPeer(any(), any(), any(), any());
        assertThat(runState.peerInteractions()).hasSize(1);
        assertThat(runState.peerInteractions().getFirst().requestSummary())
                .isEqualTo("[REDACTED: potential sensitive content]");
    }

    @Test
    void recordsSanitizedPeerInteractionAndMarksTaintedOnSuccess() {
        PeerAgentService peerService = mock(PeerAgentService.class);
        UUID peerId = UUID.randomUUID();
        when(peerService.getById(peerId)).thenReturn(new PeerAgentView(
                peerId, 0L, "DemoPeer", "https://peer.example", "https://peer.example/a2a", "1.0",
                PeerStatus.READY, true, false, null, null, null, "DemoPeer", "Demo", List.of()
        ));
        when(peerService.askPeer(eq(peerId), eq("hello"), eq(null), any()))
                .thenReturn(new PeerReply("1.0", "COMPLETED", null, "ctx-1", "hi\u202E<script>x</script>", false));

        AskPeerTool tool = new AskPeerTool(peerService, FIXED_CLOCK);
        RunState runState = new RunState(FIXED_CLOCK.instant().plusSeconds(30), 4, false, Set.of(peerId));
        ToolContext ctx = new ToolContext(Channel.LOCAL_UI, UUID.randomUUID(), runState);

        @SuppressWarnings("unchecked")
        Map<String, Object> result = (Map<String, Object>) tool.execute(
                new AskPeerTool.Args(peerId, "hello", null),
                ctx
        );

        assertThat(result).containsEntry("ok", true).containsEntry("reply", "hi<script>x</script>");
        assertThat(runState.isTainted()).isTrue();
        assertThat(runState.peerInteractions()).hasSize(1);
        assertThat(runState.peerInteractions().getFirst().peerName()).isEqualTo("DemoPeer");
        assertThat(runState.peerInteractions().getFirst().untrusted()).isTrue();
        assertThat(runState.peerInteractions().getFirst().replyText()).isEqualTo("hi<script>x</script>");
    }

    @Test
    void recordsPeerErrorWhenPeerCallFails() {
        PeerAgentService peerService = mock(PeerAgentService.class);
        UUID peerId = UUID.randomUUID();
        when(peerService.askPeer(eq(peerId), eq("hello"), eq(null), any()))
                .thenThrow(new PeerCallException(Code.TIMEOUT, "Peer timed out"));

        AskPeerTool tool = new AskPeerTool(peerService, FIXED_CLOCK);
        RunState runState = new RunState(FIXED_CLOCK.instant().plusSeconds(30), 4, false, Set.of(peerId));
        ToolContext ctx = new ToolContext(Channel.LOCAL_UI, UUID.randomUUID(), runState);

        @SuppressWarnings("unchecked")
        Map<String, Object> result = (Map<String, Object>) tool.execute(
                new AskPeerTool.Args(peerId, "hello", null),
                ctx
        );

        assertThat(result).containsEntry("ok", false).containsEntry("code", "TIMEOUT");
        assertThat(runState.peerInteractions()).hasSize(1);
        assertThat(runState.peerInteractions().getFirst().errorCode()).isEqualTo("TIMEOUT");
    }
}
