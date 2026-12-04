package dev.a2a.agent.plugin.a2a;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import dev.a2a.agent.a2a.client.PeerCallException;
import dev.a2a.agent.a2a.client.PeerCallException.Code;
import dev.a2a.agent.a2a.client.PeerReply;
import dev.a2a.agent.peer.PeerAgentDtos.PeerAgentView;
import dev.a2a.agent.peer.PeerAgentDtos.PeerSkillView;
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
import java.util.UUID;
import org.junit.jupiter.api.Test;

class A2aPeerToolsTest {

    @Test
    void listDiscoverAndAskTools_enforceQuotaAndMarkRunStateTainted() {
        PeerAgentService peerService = mock(PeerAgentService.class);
        Clock clock = Clock.fixed(Instant.parse("2026-12-04T12:00:00Z"), ZoneOffset.UTC);
        UUID peerId = UUID.randomUUID();

        PeerAgentView peerView = new PeerAgentView(
                peerId, 0L, "Weather", "https://weather.example.com", "https://weather.example.com/rpc",
                "1.0", PeerStatus.READY, true, false, null, null, null,
                "Weather", "Forecasts", List.of(new PeerSkillView("forecast", "Forecast", "Get forecast", List.of()))
        );
        when(peerService.listEnabled()).thenReturn(List.of(peerView));
        when(peerService.refresh(peerId)).thenReturn(peerView);
        when(peerService.askPeer(eq(peerId), eq("Forecast?"), eq(null), any()))
                .thenReturn(new PeerReply("1.0", "completed", "t1", "c1", "Sunny", false));

        RunState runState = new RunState(Instant.parse("2026-12-04T12:01:00Z"), 2, false);
        ToolContext ctx = new ToolContext(Channel.LOCAL_UI, UUID.randomUUID(), runState);

        ListPeersTool listTool = new ListPeersTool(peerService);
        @SuppressWarnings("unchecked")
        Map<String, Object> listed = (Map<String, Object>) listTool.execute(new ListPeersTool.Args(), ctx);
        assertThat((List<?>) listed.get("peers")).hasSize(1);
        assertThat(runState.isTainted()).isTrue();

        DiscoverPeerTool discoverTool = new DiscoverPeerTool(peerService);
        @SuppressWarnings("unchecked")
        Map<String, Object> discovered = (Map<String, Object>) discoverTool.execute(new DiscoverPeerTool.Args(peerId), ctx);
        assertThat(discovered).containsEntry("ok", true);

        AskPeerTool askTool = new AskPeerTool(peerService, clock);
        @SuppressWarnings("unchecked")
        Map<String, Object> asked = (Map<String, Object>) askTool.execute(new AskPeerTool.Args(peerId, "Forecast?", null), ctx);
        assertThat(asked).containsEntry("ok", true).containsEntry("reply", "Sunny");

        // 3rd delegation call exceeds maxPeerCalls=2
        @SuppressWarnings("unchecked")
        Map<String, Object> overLimit = (Map<String, Object>) askTool.execute(new AskPeerTool.Args(peerId, "Again?", null), ctx);
        assertThat(overLimit).containsEntry("ok", false).containsEntry("code", "PEER_CALL_LIMIT_EXCEEDED");
    }

    @Test
    void askPeerTool_mapsPeerCallExceptionCleanly() {
        PeerAgentService peerService = mock(PeerAgentService.class);
        Clock clock = Clock.systemUTC();
        UUID peerId = UUID.randomUUID();
        when(peerService.askPeer(eq(peerId), eq("Hi"), eq(null), any()))
                .thenThrow(new PeerCallException(Code.TIMEOUT, "Peer call timed out."));

        AskPeerTool tool = new AskPeerTool(peerService, clock);
        ToolContext ctx = new ToolContext(Channel.LOCAL_UI, UUID.randomUUID(), new RunState(null, 4, false));

        @SuppressWarnings("unchecked")
        Map<String, Object> res = (Map<String, Object>) tool.execute(new AskPeerTool.Args(peerId, "Hi", null), ctx);
        assertThat(res).containsEntry("ok", false).containsEntry("code", "TIMEOUT");
    }
}
