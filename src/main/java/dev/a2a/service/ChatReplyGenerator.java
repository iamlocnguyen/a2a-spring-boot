package dev.a2a.service;

import dev.a2a.dto.ChatTurn;
import java.util.List;

/**
 * Pluggable reply generator (swap stub for Gemini/OpenAI without changing ChatService).
 */
public interface ChatReplyGenerator {

    String generateReply(List<ChatTurn> history);
}
