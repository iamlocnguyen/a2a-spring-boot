package dev.a2a.dto;

public record SendMessageResponse(
        ChatSessionResponse session,
        ChatMessageResponse userMessage,
        ChatMessageResponse assistantMessage) {}
