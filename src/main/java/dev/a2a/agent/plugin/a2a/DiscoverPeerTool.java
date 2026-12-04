package dev.a2a.agent.plugin.a2a;

import dev.a2a.agent.a2a.client.PeerCallException;
import dev.a2a.agent.peer.PeerAgentDtos.PeerAgentView;
import dev.a2a.agent.peer.PeerAgentService;
import dev.a2a.agent.tool.AgentTool;
import dev.a2a.agent.tool.Risk;
import dev.a2a.agent.tool.ToolContext;
import dev.a2a.agent.tool.ToolDefinition;
import dev.a2a.common.BadRequestException;
import dev.a2a.common.ConflictException;
import dev.a2a.common.NotFoundException;
import jakarta.validation.constraints.NotNull;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Component;

/**
 * Refreshes and inspects a registered peer agent's A2A Agent Card (local UI only).
 */
@Component
public class DiscoverPeerTool implements AgentTool<DiscoverPeerTool.Args> {

    public record Args(@NotNull UUID peerId) {}

    private final PeerAgentService peerService;

    public DiscoverPeerTool(PeerAgentService peerService) {
        this.peerService = peerService;
    }

    @Override
    public ToolDefinition definition() {
        return new ToolDefinition(
                "a2a_discover_peer",
                "Fetch and refresh the live A2A Agent Card and skill list of a registered peer agent by peerId.",
                Map.of(
                        "type", "object",
                        "properties", Map.of(
                                "peerId", Map.of("type", "string", "description", "UUID of the registered peer agent")
                        ),
                        "required", List.of("peerId")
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
        if (ctx.runState() != null && !ctx.runState().tryConsumePeerCall()) {
            return Map.of(
                    "ok", false,
                    "code", "PEER_CALL_LIMIT_EXCEEDED",
                    "message", "Maximum number of peer A2A calls per run reached."
            );
        }
        if (ctx.runState() != null) {
            ctx.runState().markTainted();
        }
        try {
            PeerAgentView peer = peerService.refresh(args.peerId());
            Map<String, Object> result = new LinkedHashMap<>();
            result.put("ok", true);
            result.put("peerId", peer.id().toString());
            result.put("name", peer.name());
            result.put("status", peer.status().name());
            result.put("protocolVersion", peer.protocolVersion() != null ? peer.protocolVersion() : "");
            result.put("cardName", peer.cardName() != null ? peer.cardName() : "");
            result.put("cardDescription", peer.cardDescription() != null ? peer.cardDescription() : "");
            result.put("skills", peer.skills());
            return result;
        } catch (PeerCallException ex) {
            return Map.of("ok", false, "code", ex.code().name(), "message", ex.getMessage());
        } catch (NotFoundException ex) {
            return Map.of("ok", false, "code", "PEER_NOT_FOUND", "message", ex.getMessage());
        } catch (BadRequestException ex) {
            return Map.of("ok", false, "code", "INVALID_PEER", "message", ex.getMessage());
        } catch (ConflictException ex) {
            return Map.of("ok", false, "code", "PEER_CONFLICT", "message", ex.getMessage());
        }
    }
}
