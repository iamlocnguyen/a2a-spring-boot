package dev.a2a.dto;

import dev.a2a.entity.ChatSession;
import java.time.Instant;
import java.util.UUID;

public record ChatSessionResponse(UUID id, String title, Instant createdAt, Instant updatedAt) {

    public static final String DEFAULT_TITLE = "New Chat";

    public static ChatSessionResponse from(ChatSession session) {
        String displayTitle = session.getTitle() == null ? DEFAULT_TITLE : session.getTitle();
        return new ChatSessionResponse(
                session.getId(),
                displayTitle,
                session.getCreatedAt(),
                session.getUpdatedAt());
    }
}
