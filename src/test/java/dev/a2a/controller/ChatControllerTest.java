package dev.a2a.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import dev.a2a.dto.ChatMessageResponse;
import dev.a2a.dto.ChatSessionResponse;
import dev.a2a.dto.SendMessageResponse;
import dev.a2a.entity.ChatRole;
import dev.a2a.exception.ApiException;
import dev.a2a.exception.GlobalExceptionHandler;
import dev.a2a.service.ChatService;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

@WebMvcTest(ChatController.class)
@Import(GlobalExceptionHandler.class)
class ChatControllerTest {

    private static final Instant NOW = Instant.parse("2026-12-07T05:00:00Z");

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private ChatService chatService;

    @Test
    void createSessionAllowsEmptyBodyAndReturns201() throws Exception {
        UUID id = UUID.randomUUID();
        when(chatService.createSession(any()))
                .thenReturn(new ChatSessionResponse(id, "New Chat", NOW, NOW));

        mockMvc.perform(post("/api/chat/sessions"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").value(id.toString()))
                .andExpect(jsonPath("$.title").value("New Chat"));
    }

    @Test
    void sendMessageValidatesBlankTooLongAndNulCharacters() throws Exception {
        UUID id = UUID.randomUUID();

        mockMvc.perform(post("/api/chat/sessions/{id}/messages", id)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"content":"   "}
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON));

        String tooLong = "a".repeat(4001);
        mockMvc.perform(post("/api/chat/sessions/{id}/messages", id)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"content\":\"" + tooLong + "\"}"))
                .andExpect(status().isBadRequest());

        mockMvc.perform(post("/api/chat/sessions/{id}/messages", id)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"content\":\"hello\\u0000world\"}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void rejectsUnknownJsonFieldMalformedJsonAndInvalidUuidParam() throws Exception {
        UUID id = UUID.randomUUID();

        mockMvc.perform(post("/api/chat/sessions")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"title":"Ok","extra":123}
                                """))
                .andExpect(status().isBadRequest());

        mockMvc.perform(post("/api/chat/sessions/{id}/messages", id)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{broken-json"))
                .andExpect(status().isBadRequest());

        MvcResult badUuid = mockMvc.perform(get("/api/chat/sessions/not-a-uuid/messages"))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andReturn();
        assertThat(badUuid.getResponse().getContentAsString()).doesNotContain("not-a-uuid");
    }

    @Test
    void mapsNotFoundAndBadGatewayToProblemDetail() throws Exception {
        UUID missing = UUID.randomUUID();
        when(chatService.listMessages(eq(missing), eq(200)))
                .thenThrow(ApiException.notFound("Chat session not found."));

        mockMvc.perform(get("/api/chat/sessions/{id}/messages", missing))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.detail").value("Chat session not found."));

        when(chatService.sendMessage(eq(missing), eq("hi")))
                .thenThrow(ApiException.badGateway("Failed to generate assistant reply."));

        mockMvc.perform(post("/api/chat/sessions/{id}/messages", missing)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"content":"hi"}
                                """))
                .andExpect(status().isBadGateway())
                .andExpect(jsonPath("$.detail").value("Failed to generate assistant reply."));
    }

    @Test
    void listAndSendAndDeleteHappyPathsWork() throws Exception {
        UUID id = UUID.randomUUID();
        ChatSessionResponse session = new ChatSessionResponse(id, "Hi", NOW, NOW);
        when(chatService.listSessions(50)).thenReturn(List.of(session));
        when(chatService.sendMessage(id, "Hi")).thenReturn(new SendMessageResponse(
                session,
                new ChatMessageResponse(1L, id, ChatRole.USER, "Hi", NOW),
                new ChatMessageResponse(2L, id, ChatRole.ASSISTANT, "Hello!", NOW)));

        mockMvc.perform(get("/api/chat/sessions"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].id").value(id.toString()));

        mockMvc.perform(post("/api/chat/sessions/{id}/messages", id)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"content":"Hi"}
                                """))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.userMessage.role").value("USER"))
                .andExpect(jsonPath("$.assistantMessage.role").value("ASSISTANT"));

        mockMvc.perform(delete("/api/chat/sessions/{id}", id))
                .andExpect(status().isNoContent());
    }
}
