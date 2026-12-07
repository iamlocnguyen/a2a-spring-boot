package dev.a2a.service;

import com.google.genai.errors.ApiException;
import com.google.genai.errors.GenAiIOException;
import dev.a2a.config.A2aChatProperties;
import dev.a2a.dto.ChatTurn;
import dev.a2a.entity.ChatRole;
import dev.a2a.exception.ChatProviderException;
import dev.a2a.exception.ChatProviderException.Kind;
import java.net.SocketTimeoutException;
import java.net.http.HttpTimeoutException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.TimeoutException;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * Spring AI 2.0 {@link ChatReplyGenerator} backed by Google Gemini ({@code spring-ai-starter-model-google-genai}).
 *
 * <p>Activated only when {@code a2a.chat.provider=llm}; otherwise {@link StubChatReplyGenerator} is used.
 */
@Component
@ConditionalOnProperty(name = "a2a.chat.provider", havingValue = "llm")
public class LlmChatReplyGenerator implements ChatReplyGenerator {

    private final ChatClient chatClient;
    private final A2aChatProperties props;

    /**
     * Builds the {@link ChatClient} from Spring AI's auto-configured {@link ChatClient.Builder}
     * so observability and model options from {@code spring.ai.google.genai.chat.*} are preserved.
     *
     * @param builder Spring AI auto-configured builder.
     * @param props   Application chat properties (system prompt and history character budget).
     */
    public LlmChatReplyGenerator(ChatClient.Builder builder, A2aChatProperties props) {
        this.props = props;
        this.chatClient = builder.defaultSystem(props.systemPrompt()).build();
    }

    /**
     * Generates an assistant reply for the given conversation history using Gemini via Spring AI.
     *
     * @param history Chronological list of conversation turns (must be non-empty).
     * @return Non-blank assistant reply text.
     * @throws ChatProviderException on empty history, empty LLM response, rate limit, auth, timeout, or upstream error.
     */
    @Override
    public String generateReply(List<ChatTurn> history) {
        if (history == null || history.isEmpty()) {
            throw new ChatProviderException(Kind.EMPTY_RESPONSE, null);
        }

        List<Message> messages = toBoundedMessages(history, props.maxHistoryChars());
        try {
            String reply = chatClient.prompt().messages(messages).call().content();
            if (reply == null || reply.isBlank()) {
                throw new ChatProviderException(Kind.EMPTY_RESPONSE, null);
            }
            return reply;
        } catch (ChatProviderException ex) {
            throw ex;
        } catch (RuntimeException ex) {
            throw mapException(ex);
        }
    }

    /**
     * Converts chronological {@link ChatTurn} records to Spring AI {@link Message}s while enforcing
     * a character budget from the newest turn backwards.
     *
     * <p>Always retains the most recent turn so the user's current message is never dropped even if
     * it alone exceeds {@code maxChars}.
     *
     * @param history  Chronological turns (oldest first).
     * @param maxChars Maximum cumulative character count to include.
     * @return Bounded chronological list of Spring AI messages.
     */
    static List<Message> toBoundedMessages(List<ChatTurn> history, int maxChars) {
        List<Message> reversed = new ArrayList<>();
        int usedChars = 0;

        for (int i = history.size() - 1; i >= 0; i--) {
            ChatTurn turn = history.get(i);
            String content = turn.content() == null ? "" : turn.content();
            int turnLength = content.length();

            // Always include the latest turn so the prompt is never empty.
            if (!reversed.isEmpty() && usedChars + turnLength > maxChars) {
                break;
            }
            reversed.add(turn.role() == ChatRole.USER
                    ? new UserMessage(content)
                    : new AssistantMessage(content));
            usedChars += turnLength;
        }

        Collections.reverse(reversed);
        return reversed;
    }

    /**
     * Translates Google GenAI SDK / Spring AI runtime exceptions into provider-neutral
     * {@link ChatProviderException} categories by inspecting the cause chain.
     *
     * @param ex Caught runtime exception from {@link ChatClient}.
     * @return Categorized {@link ChatProviderException}.
     */
    static ChatProviderException mapException(RuntimeException ex) {
        Throwable cursor = ex;
        while (cursor != null) {
            if (cursor instanceof ApiException apiEx) {
                int code = apiEx.code();
                if (code == 429) {
                    return new ChatProviderException(Kind.RATE_LIMITED, ex);
                }
                if (code == 401 || code == 403) {
                    return new ChatProviderException(Kind.AUTH, ex);
                }
                if (code == 504 || code == 408) {
                    return new ChatProviderException(Kind.TIMEOUT, ex);
                }
                return new ChatProviderException(Kind.UPSTREAM, ex);
            }
            if (cursor instanceof SocketTimeoutException
                    || cursor instanceof HttpTimeoutException
                    || cursor instanceof TimeoutException) {
                return new ChatProviderException(Kind.TIMEOUT, ex);
            }
            if (cursor instanceof GenAiIOException) {
                // Keep walking cause chain in case a timeout is nested inside GenAiIOException.
                cursor = cursor.getCause();
                continue;
            }
            cursor = cursor.getCause();
        }
        return new ChatProviderException(Kind.UPSTREAM, ex);
    }
}
