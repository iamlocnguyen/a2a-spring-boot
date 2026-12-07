package dev.a2a;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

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

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class ChatApiIT {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JsonMapper jsonMapper;

    @Test
    void fullChatSessionLifecycleOnPostgreSQL() throws Exception {
        // 1. Create untitled session -> "New Chat"
        MvcResult created = mockMvc.perform(post("/api/chat/sessions"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").isNotEmpty())
                .andExpect(jsonPath("$.title").value("New Chat"))
                .andReturn();
        String sessionId = jsonMapper.readTree(created.getResponse().getContentAsString())
                .get("id").asString();

        // 2. Send first message -> auto-titles session + persists USER then ASSISTANT
        mockMvc.perform(post("/api/chat/sessions/{id}/messages", sessionId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"content":"Xin chào PostgreSQL 19!"}
                                """))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.session.title").value("Xin chào PostgreSQL 19!"))
                .andExpect(jsonPath("$.userMessage.role").value("USER"))
                .andExpect(jsonPath("$.assistantMessage.role").value("ASSISTANT"));

        // 3. Send second message -> keeps original title, appends messages in strict id ASC order
        mockMvc.perform(post("/api/chat/sessions/{id}/messages", sessionId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"content":"Tin nhắn thứ hai"}
                                """))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.session.title").value("Xin chào PostgreSQL 19!"));

        MvcResult messagesResult = mockMvc.perform(get("/api/chat/sessions/{id}/messages", sessionId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(4))
                .andExpect(jsonPath("$[0].role").value("USER"))
                .andExpect(jsonPath("$[1].role").value("ASSISTANT"))
                .andExpect(jsonPath("$[2].role").value("USER"))
                .andExpect(jsonPath("$[3].role").value("ASSISTANT"))
                .andReturn();
        JsonNode msgs = jsonMapper.readTree(messagesResult.getResponse().getContentAsString());
        assertThat(msgs.get(0).get("id").asLong()).isLessThan(msgs.get(1).get("id").asLong());
        assertThat(msgs.get(2).get("id").asLong()).isLessThan(msgs.get(3).get("id").asLong());

        // 4. Delete session -> 204, subsequent GET messages -> 404
        mockMvc.perform(delete("/api/chat/sessions/{id}", sessionId))
                .andExpect(status().isNoContent());

        mockMvc.perform(get("/api/chat/sessions/{id}/messages", sessionId))
                .andExpect(status().isNotFound());
    }
}
