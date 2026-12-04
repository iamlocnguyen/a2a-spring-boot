package dev.a2a.agent.web;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import dev.a2a.agent.a2a.A2aCardService;
import dev.a2a.agent.a2a.A2aCardService.AgentCard;
import dev.a2a.agent.a2a.A2aCardService.Capabilities;
import dev.a2a.agent.a2a.A2aCardService.Skill;
import dev.a2a.agent.llm.LlmException;
import dev.a2a.agent.llm.LlmException.Code;
import dev.a2a.agent.runtime.AgentRuntime.ToolTrace;
import dev.a2a.agent.runtime.AgentService;
import dev.a2a.agent.runtime.AgentService.ChatResponse;
import dev.a2a.agent.store.ConversationRepository;
import dev.a2a.agent.store.MemoryService;
import dev.a2a.agent.store.MemoryService.MemoryView;
import dev.a2a.agent.tool.Channel;
import dev.a2a.agent.tool.Risk;
import dev.a2a.agent.tool.ToolDefinition;
import dev.a2a.agent.tool.ToolRegistry;
import dev.a2a.common.ApiExceptionHandler;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

@WebMvcTest({AgentChatController.class, AgentMetaController.class})
@Import(ApiExceptionHandler.class)
class AgentControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private AgentService agentService;

    @MockitoBean
    private ConversationRepository conversationRepository;

    @MockitoBean
    private ToolRegistry toolRegistry;

    @MockitoBean
    private A2aCardService cardService;

    @MockitoBean
    private MemoryService memoryService;

    @Test
    void chat_returnsReplyAndToolTraces() throws Exception {
        UUID convId = UUID.randomUUID();
        when(agentService.chat(eq(null), eq("List my tasks"), eq(Channel.LOCAL_UI)))
                .thenReturn(new ChatResponse(
                        convId,
                        "COMPLETED",
                        "You have 1 task.",
                        List.of(new ToolTrace("task_list", "{}", "OK"))
                ));

        mockMvc.perform(post("/api/agent/chat")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"message": "List my tasks"}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.conversationId").value(convId.toString()))
                .andExpect(jsonPath("$.reply").value("You have 1 task."))
                .andExpect(jsonPath("$.traces[0].name").value("task_list"));
    }

    @Test
    void chat_rejectsBlankMessageAndUnknownFields() throws Exception {
        mockMvc.perform(post("/api/agent/chat")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"message": "   "}
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors.message").exists());

        mockMvc.perform(post("/api/agent/chat")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"message": "hi", "extra": "hack"}
                                """))
                .andExpect(status().isBadRequest());

        verifyNoInteractions(agentService);
    }

    @Test
    void chat_mapsLlmNotConfiguredTo503WithoutLeakingSecrets() throws Exception {
        when(agentService.chat(any(), any(), eq(Channel.LOCAL_UI)))
                .thenThrow(new LlmException(Code.NOT_CONFIGURED));

        mockMvc.perform(post("/api/agent/chat")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"message": "Hello"}
                                """))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.title").value("LLM Not Configured"))
                .andExpect(content().string(not(containsString("Exception"))));
    }

    @Test
    void metaEndpoints_returnToolsCardAndMemories() throws Exception {
        when(toolRegistry.definitions(Channel.LOCAL_UI)).thenReturn(List.of(
                new ToolDefinition("task_list", "List tasks", Map.of(), "tasks", "Task Management", Risk.READ)
        ));
        when(cardService.buildCard()).thenReturn(new AgentCard(
                "Personal A2A Agent", "Desc", "http://localhost:8080/a2a", "0.1.0", "0.3.0",
                new Capabilities(false, false), List.of("text"), List.of("text"),
                List.of(new Skill("tasks", "Task Management", "List tasks", List.of("tasks")))
        ));
        UUID memId = UUID.randomUUID();
        when(memoryService.save("preference", "Prefers dark mode"))
                .thenReturn(new MemoryView(memId, "preference", "Prefers dark mode", Instant.now(), Instant.now()));

        mockMvc.perform(get("/api/agent/tools"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].name").value("task_list"));

        mockMvc.perform(get("/api/agent/card"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.url").value("http://localhost:8080/a2a"));

        mockMvc.perform(post("/api/agent/memories")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"category": "preference", "content": "Prefers dark mode"}
                                """))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").value(memId.toString()));

        mockMvc.perform(delete("/api/agent/memories/" + memId))
                .andExpect(status().isNoContent());
    }
}
