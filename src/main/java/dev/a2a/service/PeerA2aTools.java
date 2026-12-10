package dev.a2a.service;

import dev.a2a.config.A2aOutboundProperties;
import dev.a2a.dto.PeerAgentResponse;
import dev.a2a.dto.PeerAskResponse;
import dev.a2a.dto.PeerSkillDto;
import dev.a2a.exception.ApiException;
import dev.a2a.exception.PeerCallException;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/**
 * Spring AI 2.0 {@code @Tool} adapter allowing Gemini ({@link LlmChatReplyGenerator}) to discover
 * enabled peer agents and delegate questions to them during a chat turn.
 *
 * <p>Activated only when {@code a2a.chat.provider=llm}. Every tool method catches exceptions and
 * returns short, safe {@code PEER_ERROR: <code>} strings so peer failures never crash the user's chat
 * turn or leak internal URLs/IPs/tokens to the LLM.
 */
@Component
@ConditionalOnProperty(name = "a2a.chat.provider", havingValue = "llm")
public class PeerA2aTools {

    private static final Logger log = LoggerFactory.getLogger(PeerA2aTools.class);

    private final PeerAgentService peerAgentService;
    private final int maxCallsPerTurn;
    private final JsonMapper jsonMapper;
    private final ThreadLocal<TurnState> turnState = new ThreadLocal<>();

    public PeerA2aTools(PeerAgentService peerAgentService, A2aOutboundProperties props) {
        this.peerAgentService = peerAgentService;
        this.maxCallsPerTurn = props.maxToolCallsPerTurn();
        this.jsonMapper = JsonMapper.builder().build();
    }

    /**
     * Resets the per-turn {@code askPeer} budget and success counter before a chat LLM invocation starts.
     */
    void beginTurn() {
        turnState.set(new TurnState());
    }

    /**
     * Clears the per-turn {@link ThreadLocal} state after the LLM call completes to avoid leaks on pooled threads.
     */
    void endTurn() {
        turnState.remove();
    }

    /**
     * Returns whether at least one enabled peer agent exists in the registry.
     */
    boolean hasAnyEnabledPeer() {
        return !peerAgentService.listEnabledPeers().isEmpty();
    }

    /**
     * Returns whether at least one {@link #askPeer} call succeeded during the current chat turn.
     */
    boolean hadSuccessfulPeerCall() {
        TurnState state = turnState.get();
        return state != null && state.successfulCalls > 0;
    }

    /**
     * Returns the last safe {@code PEER_ERROR} code recorded in the current turn, or {@code null} if none occurred.
     */
    String lastErrorCode() {
        TurnState state = turnState.get();
        return state == null ? null : state.lastErrorCode;
    }

    /**
     * Spring AI tool returning a compact JSON summary of all enabled peer agents and their skills.
     */
    @Tool(description = "List all enabled external peer agents with their IDs, names, descriptions, and skills.")
    public String listPeers() {
        try {
            List<PeerToolSummary> summaries = peerAgentService.listEnabledPeers().stream()
                    .map(PeerToolSummary::from)
                    .toList();
            return jsonMapper.writeValueAsString(summaries);
        } catch (RuntimeException ex) {
            log.warn("listPeers tool failed", ex);
            return "PEER_ERROR: internal";
        }
    }

    /**
     * Spring AI tool sending a self-contained question to a specific peer agent by UUID and returning
     * its sanitized reply wrapped in {@code <peer_reply>} delimiters.
     *
     * @param peerId   UUID string of the peer agent (from {@link #listPeers()}).
     * @param question Self-contained question or task text for the peer (do not include secrets or full chat history).
     * @return Delimited untrusted peer reply, or {@code PEER_ERROR: <code>} on failure.
     */
    @Tool(description = "Send a self-contained question or task to an enabled peer agent by UUID and return its reply.")
    public String askPeer(
            @ToolParam(description = "UUID of the enabled peer agent from listPeers") String peerId,
            @ToolParam(description = "Self-contained question or task for the peer agent") String question) {
        TurnState state = currentTurnState();
        UUID uuid;
        try {
            uuid = UUID.fromString(peerId == null ? "" : peerId.strip());
        } catch (IllegalArgumentException ex) {
            state.lastErrorCode = "invalid_peer_id";
            return "PEER_ERROR: invalid_peer_id";
        }

        if (state.attempts >= maxCallsPerTurn) {
            state.lastErrorCode = "call_limit_reached";
            return "PEER_ERROR: call_limit_reached";
        }
        state.attempts++;

        try {
            PeerAskResponse response = peerAgentService.askPeerForTool(uuid, question);
            state.successfulCalls++;
            return PeerOutputSanitizer.wrapUntrusted(response.peerName(), response.reply());
        } catch (PeerCallException ex) {
            state.lastErrorCode = ex.getCode().wireCode();
            return "PEER_ERROR: " + ex.getCode().wireCode();
        } catch (ApiException ex) {
            state.lastErrorCode = "rejected";
            return "PEER_ERROR: rejected";
        } catch (RuntimeException ex) {
            log.warn("askPeer tool failed for peer {}", uuid, ex);
            state.lastErrorCode = "internal";
            return "PEER_ERROR: internal";
        }
    }

    private TurnState currentTurnState() {
        TurnState state = turnState.get();
        if (state == null) {
            state = new TurnState();
            turnState.set(state);
        }
        return state;
    }

    private static final class TurnState {
        int attempts;
        int successfulCalls;
        String lastErrorCode;
    }

    private record PeerToolSummary(UUID id, String name, String description, List<String> skills) {
        private static PeerToolSummary from(PeerAgentResponse p) {
            List<String> skillLabels = p.skills().stream()
                    .map(PeerA2aTools::formatSkill)
                    .toList();
            return new PeerToolSummary(p.id(), p.name(), p.description(), skillLabels);
        }
    }

    private static String formatSkill(PeerSkillDto s) {
        return (s.description() == null || s.description().isBlank())
                ? s.name()
                : s.name() + ": " + s.description();
    }
}
