package dev.a2a.service;

import dev.a2a.dto.ChatTurn;
import dev.a2a.entity.ChatRole;
import java.util.List;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * Deterministic offline reply generator active by default ({@code a2a.chat.provider=stub}).
 */
@Component
@ConditionalOnProperty(name = "a2a.chat.provider", havingValue = "stub", matchIfMissing = true)
public class StubChatReplyGenerator implements ChatReplyGenerator {

    @Override
    public String generateReply(List<ChatTurn> history) {
        String latestUserMessage = "";
        for (int i = history.size() - 1; i >= 0; i--) {
            if (history.get(i).role() == ChatRole.USER) {
                latestUserMessage = history.get(i).content();
                break;
            }
        }
        return "Đã nhận tin nhắn (" + history.size() + " lượt trong phiên): " + latestUserMessage;
    }
}
