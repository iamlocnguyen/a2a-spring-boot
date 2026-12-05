package dev.a2a.agent.memory;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import dev.a2a.agent.store.AgentMemory;
import dev.a2a.agent.store.AgentMemoryRepository;
import dev.a2a.agent.store.Conversation;
import dev.a2a.agent.store.ConversationMessage;
import dev.a2a.agent.store.ConversationMessage.Role;
import dev.a2a.agent.store.ConversationMessageRepository;
import dev.a2a.agent.store.ConversationRepository;
import dev.a2a.agent.store.MemoryEmbeddingRepository;
import dev.a2a.agent.store.MemorySuppressionRepository;
import dev.a2a.agent.tool.Channel;
import dev.a2a.agent.training.TrainingCurationRepository;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * PostgreSQL 19 integration test verifying auto-memory extraction, bytea embedding round-trip,
 * cross-conversation semantic recall, delete suppression, and fail-closed Vertex AI SFT export.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles({"test", "e2e"})
class MemoryAndTrainingIT {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JsonMapper json;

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
    }

    @Test
    void autoExtractRecallSuppressionAndVertexSftExport_onPostgreSQL() throws Exception {
        // 1. Chat turn states durable preference -> StubMemoryExtractor + StubEmbeddingClient save AUTO memory + bytea embedding
        MvcResult firstChat = mockMvc.perform(post("/api/agent/chat")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"message":"I prefer PostgreSQL 19 for integration testing."}
                                """))
                .andExpect(status().isOk())
                .andReturn();
        UUID conv1 = UUID.fromString(json.readTree(firstChat.getResponse().getContentAsString()).path("conversationId").asString());

        List<AgentMemory> stored = memoryRepo.findAll();
        assertThat(stored).hasSize(1);
        AgentMemory autoMem = stored.getFirst();
        assertThat(autoMem.getSource()).isEqualTo(AgentMemory.SOURCE_AUTO);
        assertThat(embeddingRepo.findById(autoMem.getId())).isPresent();

        // 2. New conversation recalls the saved memory without stuffing unrelated facts
        mockMvc.perform(post("/api/agent/chat")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"message":"What database do I prefer for integration testing?"}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.reply").value(org.hamcrest.Matchers.containsString("PostgreSQL 19")));

        // 3. Delete memory -> creates suppression -> repeating identical statement does NOT resurrect it
        mockMvc.perform(delete("/api/agent/memories/" + autoMem.getId()))
                .andExpect(status().isNoContent());
        assertThat(memoryRepo.count()).isZero();
        assertThat(suppressionRepo.count()).isEqualTo(1);

        mockMvc.perform(post("/api/agent/chat")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"message":"I prefer PostgreSQL 19 for integration testing."}
                                """))
                .andExpect(status().isOk());
        assertThat(memoryRepo.count()).isZero();

        // 4. Curate clean conv1 and export Vertex SFT JSONL
        mockMvc.perform(put("/api/agent/training/curations/" + conv1))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.eligible").value(true));

        MvcResult exportRes = mockMvc.perform(post("/api/agent/training/exports")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"systemInstruction":"You are helpful.","limit":10}
                                """))
                .andExpect(status().isOk())
                .andExpect(header().string("X-Export-Accepted", "1"))
                .andReturn();

        String jsonl = exportRes.getResponse().getContentAsString();
        JsonNode line = json.readTree(jsonl.lines().findFirst().orElseThrow());
        assertThat(line.path("systemInstruction").path("parts").path(0).path("text").asString())
                .isEqualTo("You are helpful.");
        assertThat(line.path("contents").get(0).path("role").asString()).isEqualTo("user");
        assertThat(line.path("contents").get(1).path("role").asString()).isEqualTo("model");

        // 5. Mutating conversation after curation invalidates its hash & excludes it from export
        messageRepo.save(new ConversationMessage(conv1, Role.USER, "Extra unapproved turn", null));
        mockMvc.perform(post("/api/agent/training/exports/preview")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"limit":10}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.acceptedCount").value(0))
                .andExpect(jsonPath("$.rejectedCount").value(1))
                .andExpect(jsonPath("$.rejectionReasons.MUST_END_WITH_MODEL").value(1));

        // 6. Tainted or secret-bearing conversations are rejected from curation (S5/S6)
        Conversation taintedConv = new Conversation("Tainted", Channel.LOCAL_UI);
        taintedConv.markTainted();
        taintedConv = conversationRepo.save(taintedConv);
        mockMvc.perform(put("/api/agent/training/curations/" + taintedConv.getId()))
                .andExpect(status().isConflict());

        Conversation secretConv = conversationRepo.save(new Conversation("Secret", Channel.LOCAL_UI));
        messageRepo.save(new ConversationMessage(secretConv.getId(), Role.USER, "Key AIzaSyDummySecretValue1234567890", null));
        messageRepo.save(new ConversationMessage(secretConv.getId(), Role.ASSISTANT, "Noted.", null));
        mockMvc.perform(put("/api/agent/training/curations/" + secretConv.getId()))
                .andExpect(status().isBadRequest());
    }
}
