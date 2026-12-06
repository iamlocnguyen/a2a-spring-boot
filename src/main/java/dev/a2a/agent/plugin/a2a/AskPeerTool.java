package dev.a2a.agent.plugin.a2a;

import dev.a2a.agent.a2a.client.PeerCallException;
import dev.a2a.agent.a2a.client.PeerReply;
import dev.a2a.agent.peer.PeerAgentService;
import dev.a2a.agent.peer.PeerOutputSanitizer;
import dev.a2a.agent.tool.AgentTool;
import dev.a2a.agent.tool.PeerInteraction;
import dev.a2a.agent.tool.Risk;
import dev.a2a.agent.tool.ToolContext;
import dev.a2a.agent.tool.ToolDefinition;
import dev.a2a.common.BadRequestException;
import dev.a2a.common.NotFoundException;
import dev.a2a.common.SensitiveContentScanner;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.Clock;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Component;

/**
 * Delegates a question or data-gathering request to a registered peer A2A agent (local UI only).
 */
@Component
public class AskPeerTool implements AgentTool<AskPeerTool.Args> {

    public record Args(
            @NotNull UUID peerId,
            @NotBlank @Size(max = 4000) String message,
            @Size(max = 200) String contextId
    ) {}

    private final PeerAgentService peerService;
    private final Clock clock;

    public AskPeerTool(PeerAgentService peerService, Clock clock) {
        this.peerService = peerService;
        this.clock = clock;
    }

    @Override
    public ToolDefinition definition() {
        return new ToolDefinition(
                "a2a_ask_peer",
                "Send a request or data-gathering question to a discovered peer A2A agent by peerId.",
                Map.of(
                        "type", "object",
                        "properties", Map.of(
                                "peerId", Map.of("type", "string", "description", "UUID of the registered peer agent"),
                                "message", Map.of("type", "string", "description", "Minimal prompt/request to send to the peer"),
                                "contextId", Map.of("type", "string", "description", "Optional remote contextId to continue a peer thread")
                        ),
                        "required", List.of("peerId", "message")
                ),
                "a2a_orchestration",
                "A2A Peer Discovery & Delegation",
                Risk.DELEGATE,
                true
        );
    }

    @Override
    public Class<Args> argsType() {
        return Args.class;
    }

    @Override
    public Object execute(Args args, ToolContext ctx) {
        String peerName = resolvePeerName(args.peerId());
        String requestSummary = PeerOutputSanitizer.sanitizeAndRedactSecrets(args.message().trim(), 500);
        if (SensitiveContentScanner.containsSecret(args.message())) {
            recordInteraction(ctx, new PeerInteraction(
                    args.peerId(),
                    peerName,
                    requestSummary,
                    "",
                    "BLOCKED",
                    "OUTBOUND_SECRET_BLOCKED",
                    false,
                    false
            ));
            return Map.of(
                    "ok", false,
                    "code", "OUTBOUND_SECRET_BLOCKED",
                    "message", "Outbound peer message blocked because it appears to contain a secret."
            );
        }
        if (ctx.runState() != null && !ctx.runState().isPeerAllowed(args.peerId())) {
            recordInteraction(ctx, new PeerInteraction(
                    args.peerId(),
                    peerName,
                    requestSummary,
                    "",
                    "BLOCKED",
                    "PEER_NOT_ALLOWED",
                    false,
                    false
            ));
            return Map.of(
                    "ok", false,
                    "code", "PEER_NOT_ALLOWED",
                    "message", "Peer agent is not enabled in the allowed peer list for this turn."
            );
        }
        if (ctx.runState() != null && !ctx.runState().tryConsumePeerCall()) {
            recordInteraction(ctx, new PeerInteraction(
                    args.peerId(),
                    peerName,
                    requestSummary,
                    "",
                    "BLOCKED",
                    "PEER_CALL_LIMIT_EXCEEDED",
                    false,
                    false
            ));
            return Map.of(
                    "ok", false,
                    "code", "PEER_CALL_LIMIT_EXCEEDED",
                    "message", "Maximum number of peer A2A calls per run reached."
            );
        }
        if (ctx.runState() != null) {
            ctx.runState().markTainted();
        }
        Duration remaining = ctx.runState() != null
                ? ctx.runState().remainingTime(clock)
                : Duration.ofSeconds(20);
        try {
            PeerReply reply = peerService.askPeer(
                    args.peerId(),
                    args.message().trim(),
                    args.contextId(),
                    remaining
            );
            String safeReply = PeerOutputSanitizer.sanitizeAndRedactSecrets(
                    reply.text(),
                    PeerOutputSanitizer.DEFAULT_MAX_CODE_POINTS
            );
            recordInteraction(ctx, new PeerInteraction(
                    args.peerId(),
                    peerName,
                    requestSummary,
                    PeerOutputSanitizer.sanitizeAndRedactSecrets(reply.text(), 2_000),
                    reply.state(),
                    null,
                    true,
                    reply.truncated()
            ));
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("ok", true);
            out.put("peerId", args.peerId().toString());
            out.put("peerName", peerName);
            out.put("protocolVersion", reply.protocolVersion());
            out.put("state", reply.state());
            if (reply.taskId() != null) {
                out.put("taskId", reply.taskId());
            }
            if (reply.contextId() != null) {
                out.put("contextId", reply.contextId());
            }
            out.put("reply", safeReply);
            out.put("truncated", reply.truncated());
            return out;
        } catch (PeerCallException ex) {
            recordInteraction(ctx, new PeerInteraction(
                    args.peerId(),
                    peerName,
                    requestSummary,
                    "",
                    "ERROR",
                    ex.code().name(),
                    true,
                    false
            ));
            return Map.of("ok", false, "code", ex.code().name(), "message", ex.getMessage());
        } catch (NotFoundException ex) {
            recordInteraction(ctx, new PeerInteraction(
                    args.peerId(),
                    peerName,
                    requestSummary,
                    "",
                    "ERROR",
                    "PEER_NOT_FOUND",
                    false,
                    false
            ));
            return Map.of("ok", false, "code", "PEER_NOT_FOUND", "message", ex.getMessage());
        } catch (BadRequestException ex) {
            recordInteraction(ctx, new PeerInteraction(
                    args.peerId(),
                    peerName,
                    requestSummary,
                    "",
                    "ERROR",
                    "INVALID_PEER",
                    false,
                    false
            ));
            return Map.of("ok", false, "code", "INVALID_PEER", "message", ex.getMessage());
        }
    }

    private String resolvePeerName(UUID peerId) {
        try {
            return peerService.getById(peerId).name();
        } catch (RuntimeException ex) {
            return peerId.toString();
        }
    }

    private static void recordInteraction(ToolContext ctx, PeerInteraction interaction) {
        if (ctx.runState() != null) {
            ctx.runState().recordPeerInteraction(interaction);
        }
    }
}
