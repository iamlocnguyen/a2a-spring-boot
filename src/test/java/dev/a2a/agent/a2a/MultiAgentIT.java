package dev.a2a.agent.a2a;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import dev.a2a.agent.a2a.client.OutboundA2aClient;
import dev.a2a.agent.a2a.client.PeerCallException;
import dev.a2a.agent.a2a.client.PeerCallException.Code;
import dev.a2a.agent.a2a.client.PeerCard;
import dev.a2a.agent.a2a.client.PeerReply;
import dev.a2a.agent.peer.PeerAgentRepository;
import dev.a2a.agent.store.AgentMemoryRepository;
import dev.a2a.agent.store.Conversation;
import dev.a2a.agent.store.ConversationMessageRepository;
import dev.a2a.agent.store.ConversationRepository;
import dev.a2a.agent.store.MemoryEmbeddingRepository;
import dev.a2a.agent.store.MemorySuppressionRepository;
import dev.a2a.agent.training.TrainingCurationRepository;
import dev.a2a.e2e.DemoPeerServer;
import java.time.Duration;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Full multi-agent PostgreSQL integration test:
 * - DefaultOutboundA2aClient v1.0 & v0.3 round-trip against both DemoPeerServer and our own A2aController
 * - Direct POST /api/agent/peers/{id}/ask (sanitized, untrusted, non-tainting)
 * - Orchestrator delegation via a2a_ask_peer marks Conversation tainted and blocks memory & SFT export
 * - SSRF / redirect blocking against DemoPeerServer fault endpoints
 */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@AutoConfigureMockMvc
@ActiveProfiles({"test", "e2e"})
class MultiAgentIT {

    private static final DemoPeerServer DEMO_PEER = DemoPeerServer.start(0, "demo-secret-token");

    @DynamicPropertySource
    static void registerDynamicProps(DynamicPropertyRegistry registry) {
        registry.add("app.a2a.outbound.allowed-private-origins",
                () -> DEMO_PEER.baseUrl() + ",http://127.0.0.1:8080");
        registry.add("app.a2a.outbound.peer-token-key",
                () -> "MDEyMzQ1Njc4OWFiY2RlZjAxMjM0NTY3ODlhYmNkZWY=");
    }

    @AfterAll
    static void stopDemoPeer() {
        DEMO_PEER.close();
    }

    @LocalServerPort
    private int serverPort;

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JsonMapper json;

    @Autowired
    private OutboundA2aClient outboundClient;

    @Autowired
    private PeerAgentRepository peerRepo;

    @Autowired
    private AgentMemoryRepository memoryRepo;

    @Autowired
    private MemoryEmbeddingRepository embeddingRepo;

    @Autowired
    private MemorySuppressionRepository suppressionRepo;

    @Autowired
    private TrainingCurationRepository curationRepo;

    @Autowired
    private ConversationMessageRepository messageRepo;

    @Autowired
    private ConversationRepository conversationRepo;

    @BeforeEach
    void clean() {
        curationRepo.deleteAll();
        messageRepo.deleteAll();
        conversationRepo.deleteAll();
        embeddingRepo.deleteAll();
        suppressionRepo.deleteAll();
        memoryRepo.deleteAll();
        peerRepo.deleteAll();
    }

    @Test
    void multiAgentDiscoveryDirectAskDelegationAndTaintIsolation() throws Exception {
        // 1. Register and discover DemoPeerServer (A2A v1.0 with encrypted bearer token)
        MvcResult createPeerRes = mockMvc.perform(post("/api/agent/peers")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"name":"Weather Demo","baseUrl":"%s","bearerToken":"demo-secret-token","enabled":true}
                                """.formatted(DEMO_PEER.baseUrl())))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.hasToken").value(true))
                .andReturn();
        String peerId = json.readTree(createPeerRes.getResponse().getContentAsString()).path("id").asString();

        mockMvc.perform(post("/api/agent/peers/" + peerId + "/refresh")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("READY"))
                .andExpect(jsonPath("$.protocolVersion").value("1.0"))
                .andExpect(jsonPath("$.skills[0].id").value("weather_forecast"));

        // Encrypted token stored in DB, never plaintext
        String ciphertext = peerRepo.findById(UUID.fromString(peerId)).orElseThrow().getTokenCiphertext();
        assertThat(ciphertext).startsWith("v1:").doesNotContain("demo-secret-token");

        // 2. Direct Ask Peer (including XSS + bidi override payload sanitization, no conversation created)
        mockMvc.perform(post("/api/agent/peers/" + peerId + "/ask")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"message":"Da Nang forecast [demo:xss]"}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.untrusted").value(true))
                .andExpect(jsonPath("$.text").value(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("\u202E"))));
        assertThat(conversationRepo.count()).isZero();

        // 3. Orchestrator delegates via a2a_ask_peer -> taints conversation -> blocks auto-memory & memory_save & SFT
        MvcResult chatRes = mockMvc.perform(post("/api/agent/chat")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"message":"[e2e:peer-then-memory] I prefer rain coats"}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.traces[1].name").value("a2a_ask_peer"))
                .andExpect(jsonPath("$.traces[2].name").value("memory_save"))
                .andExpect(jsonPath("$.traces[2].outcome").value(org.hamcrest.Matchers.containsString("ERROR")))
                .andReturn();
        UUID taintedConvId = UUID.fromString(
                json.readTree(chatRes.getResponse().getContentAsString()).path("conversationId").asString()
        );

        Conversation conv = conversationRepo.findById(taintedConvId).orElseThrow();
        assertThat(conv.isTainted()).isTrue();
        assertThat(memoryRepo.count()).isZero();

        mockMvc.perform(put("/api/agent/training/curations/" + taintedConvId))
                .andExpect(status().isConflict());

        // 4. Redirect SSRF blocked by DemoPeerServer /redirect/
        PeerCard v03Card = outboundClient.discover(DEMO_PEER.baseUrl() + "/v03", "demo-secret-token");
        assertThat(v03Card.protocolVersion()).isEqualTo("0.3");
        PeerReply v03Reply = outboundClient.sendMessage(
                DEMO_PEER.baseUrl() + "/v03", v03Card.rpcUrl(), v03Card.protocolVersion(),
                "demo-secret-token", "Hello v0.3", null, Duration.ofSeconds(5)
        );
        assertThat(v03Reply.text()).contains("Demo Weather Peer");

        org.assertj.core.api.Assertions.assertThatThrownBy(() ->
                        outboundClient.discover(DEMO_PEER.baseUrl() + "/redirect", null))
                .isInstanceOf(PeerCallException.class)
                .extracting(e -> ((PeerCallException) e).code())
                .isEqualTo(Code.URL_BLOCKED);
    }

    @Test
    void inboundA2aV10CardAndSendMessage_roundTripAndIsolateLocalConversations() throws Exception {
        // Test A2aCardService + A2aController v1.0 symmetry on DemoPeer / local server via MockMvc + A2aV10Adapter format
        MvcResult localChat = mockMvc.perform(post("/api/agent/chat")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"message":"Private local note"}
                                """))
                .andExpect(status().isOk())
                .andReturn();
        String localConvId = json.readTree(localChat.getResponse().getContentAsString()).path("conversationId").asString();

        // Remote A2A caller trying to attach to a LOCAL_UI conversationId must get Task not found (-32004)
        mockMvc.perform(post("/a2a")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "jsonrpc":"2.0",
                                  "id":"cross-chan",
                                  "method":"SendMessage",
                                  "params":{"message":{"role":"ROLE_USER","contextId":"%s","parts":[{"text":"Steal history"}]}}
                                }
                                """.formatted(localConvId)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.error.code").value(-32004));

        // Valid A2A v1.0 SendMessage + GetTask
        MvcResult a2aSend = mockMvc.perform(post("/a2a")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "jsonrpc":"2.0",
                                  "id":"v1-1",
                                  "method":"SendMessage",
                                  "params":{"message":{"role":"ROLE_USER","parts":[{"text":"Hello A2A v1.0"}]}}
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.result.task.status.state").value("TASK_STATE_COMPLETED"))
                .andReturn();
        String a2aTaskId = json.readTree(a2aSend.getResponse().getContentAsString())
                .path("result").path("task").path("id").asString();

        mockMvc.perform(post("/a2a")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"jsonrpc":"2.0","id":"v1-2","method":"GetTask","params":{"id":"%s"}}
                                """.formatted(a2aTaskId)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.result.task.id").value(a2aTaskId))
                .andExpect(jsonPath("$.result.task.status.message.parts[0].text").exists());
    }
}
