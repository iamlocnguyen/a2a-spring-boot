package dev.a2a.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public record SendChatMessageRequest(
        @NotBlank(message = "Message content is required")
        @Size(max = 4000, message = "Message content must be at most 4000 characters")
        @Pattern(regexp = "^[^\\u0000]*$", message = "Message content must not contain NUL characters")
        String content) {}
