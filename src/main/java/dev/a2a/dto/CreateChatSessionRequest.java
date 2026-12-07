package dev.a2a.dto;

import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public record CreateChatSessionRequest(
        @Size(max = 120, message = "Title must be at most 120 characters")
        @Pattern(regexp = "^[^\\u0000]*$", message = "Title must not contain NUL characters")
        String title) {}
