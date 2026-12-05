package dev.a2a.agent.a2a;

import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import dev.a2a.agent.a2a.A2aCardService.AgentCard;
import dev.a2a.agent.a2a.A2aCardService.Capabilities;
import dev.a2a.agent.a2a.A2aCardService.Skill;
import dev.a2a.agent.runtime.AgentService;
import dev.a2a.agent.runtime.AgentService.ChatResponse;
import dev.a2a.agent.tool.Channel;
import dev.a2a.common.ApiExceptionHandler;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

@WebMvcTest(A2aController.class)
@Import(ApiExceptionHandler.class)
@TestPropertySource(properties = "app.a2a.inbound-token=secret-a2a-token")
class A2aControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private A2aCardService cardService;

    @MockitoBean
    private AgentService agentService;

    @Test
    void agentCard_servesBothWellKnownPathsWithoutAuth() throws Exception {
        when(cardService.buildCard()).thenReturn(new AgentCard(
                "Personal A2A Agent", "Desc", "http://localhost:8080/a2a", "0.1.0", "0.3.0",
                new Capabilities(false, false), List.of("text"), List.of("text"),
                List.of(new Skill("tasks", "Task Management", "List tasks", List.of("tasks")))
        ));

        mockMvc.perform(get("/.well-known/agent.json"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value("Personal A2A Agent"))
                .andExpect(jsonPath("$.skills[0].id").value("tasks"));

        mockMvc.perform(get("/.well-known/agent-card.json"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.url").value("http://localhost:8080/a2a"));
    }

    @Test
    void jsonRpc_requiresValidBearerTokenWhenConfigured() throws Exception {
        String body = """
                {
                  "jsonrpc": "2.0",
                  "id": 1,
                  "method": "message/send",
                  "params": {"message": {"role": "user", "parts": [{"type": "text", "text": "Hi"}]}}
                }
                """;

        mockMvc.perform(post("/a2a").contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error.code").value(-32001));

        mockMvc.perform(post("/a2a")
                        .header("Authorization", "Bearer wrong-token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isUnauthorized());

        verifyNoInteractions(agentService);
    }

    @Test
    void jsonRpc_handlesMessageSendAndRejectsInvalidRequests() throws Exception {
        UUID convId = UUID.randomUUID();
        when(agentService.chat(eq(null), eq("What tasks are open?"), eq(Channel.A2A)))
                .thenReturn(new ChatResponse(convId, "COMPLETED", "2 tasks open.", List.of()));

        mockMvc.perform(post("/a2a")
                        .header("Authorization", "Bearer secret-a2a-token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "jsonrpc": "2.0",
                                  "id": "req-1",
                                  "method": "message/send",
                                  "params": {"message": {"role": "user", "parts": [{"type": "text", "text": "What tasks are open?"}]}}
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.jsonrpc").value("2.0"))
                .andExpect(jsonPath("$.id").value("req-1"))
                .andExpect(jsonPath("$.result.id").value(convId.toString()))
                .andExpect(jsonPath("$.result.status.state").value("completed"))
                .andExpect(jsonPath("$.result.status.message.parts[0].text").value("2 tasks open."));

        mockMvc.perform(post("/a2a")
                        .header("Authorization", "Bearer secret-a2a-token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"jsonrpc": "2.0", "id": 2, "method": "unknown/method", "params": {}}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.error.code").value(-32601));

        mockMvc.perform(post("/a2a")
                        .header("Authorization", "Bearer secret-a2a-token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{bad-json"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value(-32700));
    }

    @Test
    void jsonRpc_v10SendMessageAndGetTask_supportDualDialectAndRejectConflictingContextId() throws Exception {
        UUID convId = UUID.randomUUID();
        when(agentService.chat(eq(null), eq("Hello v1.0"), eq(Channel.A2A)))
                .thenReturn(new ChatResponse(convId, "COMPLETED", "Reply v1.0", List.of()));

        mockMvc.perform(post("/a2a")
                        .header("Authorization", "Bearer secret-a2a-token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "jsonrpc": "2.0",
                                  "id": "v1-send",
                                  "method": "SendMessage",
                                  "params": {
                                    "configuration": {"acceptedOutputModes": ["text/plain"]},
                                    "message": {
                                      "role": "ROLE_USER",
                                      "messageId": "m-1",
                                      "parts": [{"text": "Hello v1.0"}]
                                    }
                                  }
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.result.task.id").value(convId.toString()))
                .andExpect(jsonPath("$.result.task.status.state").value("TASK_STATE_COMPLETED"))
                .andExpect(jsonPath("$.result.task.status.message.role").value("ROLE_AGENT"))
                .andExpect(jsonPath("$.result.task.status.message.parts[0].text").value("Reply v1.0"));

        // Conflicting contextId between params.contextId and params.message.contextId -> -32602
        UUID id1 = UUID.randomUUID();
        UUID id2 = UUID.randomUUID();
        mockMvc.perform(post("/a2a")
                        .header("Authorization", "Bearer secret-a2a-token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "jsonrpc": "2.0",
                                  "id": "v1-conflict",
                                  "method": "SendMessage",
                                  "params": {
                                    "contextId": "%s",
                                    "message": {
                                      "role": "ROLE_USER",
                                      "contextId": "%s",
                                      "parts": [{"text": "Hi"}]
                                    }
                                  }
                                }
                                """.formatted(id1, id2)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value(-32602));
    }
}
