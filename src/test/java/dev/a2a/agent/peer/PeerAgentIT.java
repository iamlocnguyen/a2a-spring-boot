package dev.a2a.agent.peer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import dev.a2a.agent.a2a.client.OutboundA2aProperties;
import dev.a2a.agent.a2a.client.PeerUrlPolicy;
import dev.a2a.agent.peer.PeerAgentDtos.PeerAgentView;
import dev.a2a.agent.tool.Channel;
import dev.a2a.agent.tool.ToolDefinition;
import dev.a2a.agent.tool.ToolRegistry;
import java.net.InetAddress;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import tools.jackson.databind.json.JsonMapper;

/**
 * Full-stack PostgreSQL integration test for PeerAgent persistence, unique constraints,
 * optimistic locking, and default orchestrator tool configuration.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class PeerAgentIT {

    @TestConfiguration
    static class DeterministicPeerDnsConfig {
        @Bean
        @Primary
        PeerUrlPolicy peerUrlPolicy(OutboundA2aProperties props) {
            return new PeerUrlPolicy(props, host -> {
                if (host != null && host.endsWith(".example.com")) {
                    return new InetAddress[]{InetAddress.getByAddress(host, new byte[]{93, (byte) 184, (byte) 216, 34})};
                }
                return InetAddress.getAllByName(host);
            });
        }
    }

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JsonMapper jsonMapper;

    @Autowired
    private PeerAgentRepository peerRepository;

    @Autowired
    private ToolRegistry toolRegistry;

    @BeforeEach
    void cleanPeers() {
        peerRepository.deleteAll();
    }

    @Test
    void peerLifecycleAndDefaultOrchestratorTools_onPostgreSQL() throws Exception {
        assertThat(toolRegistry.definitions(Channel.LOCAL_UI))
                .extracting(ToolDefinition::name)
                .contains("a2a_list_peers", "a2a_discover_peer", "a2a_ask_peer", "task_list", "task_get")
                .doesNotContain("task_create", "task_update_status", "task_delete");

        assertThat(toolRegistry.definitions(Channel.A2A))
                .extracting(ToolDefinition::name)
                .doesNotContain("a2a_list_peers", "a2a_discover_peer", "a2a_ask_peer");

        MvcResult createResult = mockMvc.perform(post("/api/agent/peers")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"name":"Weather Peer","baseUrl":"https://weather.example.com","enabled":true}
                                """))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("NEVER_SYNCED"))
                .andReturn();

        PeerAgentView created = jsonMapper.readValue(
                createResult.getResponse().getContentAsString(),
                PeerAgentView.class
        );

        // Duplicate name -> 409 Conflict
        mockMvc.perform(post("/api/agent/peers")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"name":"Weather Peer","baseUrl":"https://other.example.com","enabled":true}
                                """))
                .andExpect(status().isConflict());

        // Update & verify version increments
        mockMvc.perform(put("/api/agent/peers/{id}", created.id())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"version":0,"name":"Weather Peer Updated","baseUrl":"https://weather.example.com","enabled":true}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.version").value(1));

        // Stale delete -> 409; current version delete -> 204
        mockMvc.perform(delete("/api/agent/peers/{id}", created.id()).param("version", "0"))
                .andExpect(status().isConflict());
        mockMvc.perform(delete("/api/agent/peers/{id}", created.id()).param("version", "1"))
                .andExpect(status().isNoContent());
        mockMvc.perform(get("/api/agent/peers/{id}", created.id()))
                .andExpect(status().isNotFound());
    }
}
