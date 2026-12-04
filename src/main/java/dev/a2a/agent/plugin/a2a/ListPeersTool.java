package dev.a2a.agent.plugin.a2a;

import dev.a2a.agent.peer.PeerAgentDtos.PeerAgentView;
import dev.a2a.agent.peer.PeerAgentService;
import dev.a2a.agent.tool.AgentTool;
import dev.a2a.agent.tool.Risk;
import dev.a2a.agent.tool.ToolContext;
import dev.a2a.agent.tool.ToolDefinition;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;

/**
 * Lists enabled registered peer A2A agents and their cached skills (local UI only).
 */
@Component
public class ListPeersTool implements AgentTool<ListPeersTool.Args> {

    public record Args() {}

    private final PeerAgentService peerService;

    public ListPeersTool(PeerAgentService peerService) {
        this.peerService = peerService;
    }

    @Override
    public ToolDefinition definition() {
        return new ToolDefinition(
                "a2a_list_peers",
                "List registered peer A2A agents and their cached skills so you can pick the right agent to inspect or ask.",
                Map.of(
                        "type", "object",
                        "properties", Map.of(),
                        "required", List.of()
                ),
                "a2a_orchestration",
                "A2A Peer Discovery & Delegation",
                Risk.READ,
                true
        );
    }

    @Override
    public Class<Args> argsType() {
        return Args.class;
    }

    @Override
    public Object execute(Args args, ToolContext ctx) {
        List<PeerAgentView> peers = peerService.listEnabled();
        if (!peers.isEmpty() && ctx.runState() != null) {
            // External peer card descriptions/skills enter LLM context as untrusted data.
            ctx.runState().markTainted();
        }
        List<Map<String, Object>> summaries = peers.stream()
                .map(p -> {
                    Map<String, Object> item = new LinkedHashMap<>();
                    item.put("peerId", p.id().toString());
                    item.put("name", p.name());
                    item.put("status", p.status().name());
                    item.put("protocolVersion", p.protocolVersion() != null ? p.protocolVersion() : "");
                    item.put("description", p.cardDescription() != null ? p.cardDescription() : "");
                    item.put("skills", p.skills());
                    return item;
                })
                .toList();
        return Map.of("peers", summaries);
    }
}
