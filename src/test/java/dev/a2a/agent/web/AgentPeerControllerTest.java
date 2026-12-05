package dev.a2a.agent.web;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import dev.a2a.agent.a2a.client.PeerCallException;
import dev.a2a.agent.a2a.client.PeerCallException.Code;
import dev.a2a.agent.peer.PeerAgentDtos.AskPeerResponse;
import dev.a2a.agent.peer.PeerAgentDtos.PeerAgentView;
import dev.a2a.agent.peer.PeerAgentDtos.PeerSkillView;
import dev.a2a.agent.peer.PeerAgentService;
import dev.a2a.agent.peer.PeerStatus;
import dev.a2a.common.ApiExceptionHandler;
import dev.a2a.common.ConflictException;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

@WebMvcTest(AgentPeerController.class)
@Import(ApiExceptionHandler.class)
class AgentPeerControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private PeerAgentService peerService;

    @Test
    void crudAndRefreshEndpoints_returnNonSecretPeerViews() throws Exception {
        UUID id = UUID.randomUUID();
        PeerAgentView created = new PeerAgentView(
                id, 0L, "Weather", "https://weather.example.com", null, null,
                PeerStatus.NEVER_SYNCED, true, true, null, null, null, null, null, List.of()
        );
        PeerAgentView refreshed = new PeerAgentView(
                id, 1L, "Weather", "https://weather.example.com", "https://weather.example.com/rpc", "1.0",
                PeerStatus.READY, true, true, null, Instant.now(), Instant.now(),
                "Weather", "Forecasts", List.of(new PeerSkillView("forecast", "Forecast", "Get forecast", List.of("weather")))
        );

        when(peerService.listAll()).thenReturn(List.of(created));
        when(peerService.create(any())).thenReturn(created);
        when(peerService.refresh(id)).thenReturn(refreshed);

        mockMvc.perform(get("/api/agent/peers"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].hasToken").value(true))
                .andExpect(content().string(not(containsString("tokenCiphertext"))));

        mockMvc.perform(post("/api/agent/peers")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"name":"Weather","baseUrl":"https://weather.example.com","bearerToken":"sec","enabled":true}
                                """))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.hasToken").value(true))
                .andExpect(content().string(not(containsString("sec"))));

        mockMvc.perform(post("/api/agent/peers/" + id + "/refresh")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("READY"))
                .andExpect(jsonPath("$.skills[0].id").value("forecast"));

        mockMvc.perform(delete("/api/agent/peers/" + id).param("version", "1"))
                .andExpect(status().isNoContent());
    }

    @Test
    void validationUnknownFieldsCsrfMediaTypeAndErrorMappings_returnProblemDetail() throws Exception {
        UUID id = UUID.randomUUID();

        // S1: blank name, unknown field, missing version on delete
        mockMvc.perform(post("/api/agent/peers")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"name":"  ","baseUrl":"https://weather.example.com"}
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors.name").exists());

        mockMvc.perform(post("/api/agent/peers")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"name":"Weather","baseUrl":"https://weather.example.com","hack":"x"}
                                """))
                .andExpect(status().isBadRequest());

        mockMvc.perform(delete("/api/agent/peers/" + id))
                .andExpect(status().isBadRequest());

        verifyNoInteractions(peerService);

        // S3/S10: refresh without application/json fails with 415
        mockMvc.perform(post("/api/agent/peers/" + id + "/refresh"))
                .andExpect(status().isUnsupportedMediaType());

        // S6: SSRF / peer auth / timeout mappings (401 from peer -> 502, never 401)
        when(peerService.create(any())).thenThrow(new PeerCallException(Code.URL_BLOCKED, "Blocked SSRF URL."));
        mockMvc.perform(post("/api/agent/peers")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"name":"Local","baseUrl":"http://169.254.169.254"}
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.title").value("Peer URL Blocked"));

        doThrow(new PeerCallException(Code.PEER_AUTH_FAILED, "Peer rejected auth."))
                .when(peerService).refresh(id);
        mockMvc.perform(post("/api/agent/peers/" + id + "/refresh")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isBadGateway());

        doThrow(new PeerCallException(Code.TIMEOUT, "Timed out."))
                .when(peerService).refresh(id);
        mockMvc.perform(post("/api/agent/peers/" + id + "/refresh")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isGatewayTimeout());

        // S4/S7: optimistic lock & unique constraint -> 409
        when(peerService.update(eq(id), any())).thenThrow(new ConflictException("Stale version"));
        mockMvc.perform(put("/api/agent/peers/" + id)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"version":0,"name":"Weather","baseUrl":"https://weather.example.com"}
                                """))
                .andExpect(status().isConflict());

        doThrow(new DataIntegrityViolationException("duplicate key value violates unique constraint \"uk_peer_agent_name\""))
                .when(peerService).create(any());
        mockMvc.perform(post("/api/agent/peers")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"name":"Dup","baseUrl":"https://dup.example.com"}
                                """))
                .andExpect(status().isConflict());
    }

    @Test
    void askPeerEndpoint_returnsUntrustedReplyAndRejectsInvalidPayloads() throws Exception {
        UUID id = UUID.randomUUID();
        when(peerService.askPeerDirect(eq(id), any()))
                .thenReturn(new AskPeerResponse(id, "Sunny 24C", "ctx-1", "completed", "1.0", false, true));

        mockMvc.perform(post("/api/agent/peers/" + id + "/ask")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"message":"What is the weather?","contextId":"ctx-1"}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.text").value("Sunny 24C"))
                .andExpect(jsonPath("$.untrusted").value(true))
                .andExpect(jsonPath("$.protocolVersion").value("1.0"));

        mockMvc.perform(post("/api/agent/peers/" + id + "/ask")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"message":"hi","url":"https://evil.example.com"}
                                """))
                .andExpect(status().isBadRequest());

        mockMvc.perform(post("/api/agent/peers/" + id + "/ask")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"message":"   "}
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors.message").exists());
    }
}
