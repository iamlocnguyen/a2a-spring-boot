package dev.a2a.dto;

import dev.a2a.entity.ChatMessage;
import dev.a2a.entity.ChatRole;
import java.time.Instant;
import java.util.UUID;

public record ChatMessageResponse(
        Long id,
        UUID sessionId,
        ChatRole role,
        String content,
        Instant createdAt) {

    public static ChatMessageResponse from(ChatMessage message, UUID sessionId) {
        return new ChatMessageResponse(
                message.getId(),
                sessionId,
                message.getRole(),
                message.getContent(),
                message.getCreatedAt());
    }
}
