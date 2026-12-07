package dev.a2a.dto;

import dev.a2a.entity.ChatMessage;
import dev.a2a.entity.ChatRole;

public record ChatTurn(ChatRole role, String content) {

    public static ChatTurn from(ChatMessage message) {
        return new ChatTurn(message.getRole(), message.getContent());
    }
}
