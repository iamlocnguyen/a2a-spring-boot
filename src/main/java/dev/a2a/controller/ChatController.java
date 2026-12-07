package dev.a2a.controller;

import dev.a2a.dto.ChatMessageResponse;
import dev.a2a.dto.ChatSessionResponse;
import dev.a2a.dto.CreateChatSessionRequest;
import dev.a2a.dto.SendChatMessageRequest;
import dev.a2a.dto.SendMessageResponse;
import dev.a2a.service.ChatService;
import jakarta.validation.Valid;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/chat/sessions")
public class ChatController {

    private final ChatService chatService;

    public ChatController(ChatService chatService) {
        this.chatService = chatService;
    }

    @GetMapping
    public List<ChatSessionResponse> listSessions(@RequestParam(defaultValue = "50") int limit) {
        return chatService.listSessions(limit);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public ChatSessionResponse createSession(
            @Valid @RequestBody(required = false) CreateChatSessionRequest request) {
        return chatService.createSession(request);
    }

    @GetMapping("/{id}/messages")
    public List<ChatMessageResponse> listMessages(
            @PathVariable UUID id,
            @RequestParam(defaultValue = "200") int limit) {
        return chatService.listMessages(id, limit);
    }

    @PostMapping("/{id}/messages")
    @ResponseStatus(HttpStatus.CREATED)
    public SendMessageResponse sendMessage(
            @PathVariable UUID id,
            @Valid @RequestBody SendChatMessageRequest request) {
        return chatService.sendMessage(id, request.content());
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteSession(@PathVariable UUID id) {
        chatService.deleteSession(id);
    }
}
