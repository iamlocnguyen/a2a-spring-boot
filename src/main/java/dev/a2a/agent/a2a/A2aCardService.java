package dev.a2a.agent.a2a;

import dev.a2a.agent.runtime.AgentProperties;
import dev.a2a.agent.tool.Channel;
import dev.a2a.agent.tool.ToolDefinition;
import dev.a2a.agent.tool.ToolRegistry;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/**
 * Dynamically builds the A2A Agent Card from AgentProperties and ToolRegistry
 * so any newly plugged-in AgentTool allowed on Channel.A2A appears automatically,
 * advertising both legacy v0.3 top-level URL and A2A v1.0 supportedInterfaces.
 */
@Service
public class A2aCardService {

    public record Capabilities(boolean streaming, boolean pushNotifications) {}

    public record Skill(String id, String name, String description, List<String> tags) {}

    public record AgentInterface(String url, String protocolBinding, String protocolVersion) {}

    public record AgentCard(
            String name,
            String description,
            String url,
            String version,
            String protocolVersion,
            Capabilities capabilities,
            List<String> defaultInputModes,
            List<String> defaultOutputModes,
            List<Skill> skills,
            List<AgentInterface> supportedInterfaces
    ) {
        public AgentCard(
                String name,
                String description,
                String url,
                String version,
                String protocolVersion,
                Capabilities capabilities,
                List<String> defaultInputModes,
                List<String> defaultOutputModes,
                List<Skill> skills
        ) {
            this(name, description, url, version, protocolVersion, capabilities,
                    defaultInputModes, defaultOutputModes, skills, List.of());
        }
    }

    private final AgentProperties props;
    private final ToolRegistry registry;
    private final String publicUrl;

    public A2aCardService(
            AgentProperties props,
            ToolRegistry registry,
            @Value("${app.a2a.public-url:http://localhost:8080}") String publicUrl
    ) {
        this.props = props;
        this.registry = registry;
        this.publicUrl = trimTrailingSlash(publicUrl);
    }

    public AgentCard buildCard() {
        List<ToolDefinition> a2aTools = registry.definitions(Channel.A2A);
        Map<String, Skill> grouped = new LinkedHashMap<>();
        for (ToolDefinition tool : a2aTools) {
            grouped.computeIfAbsent(
                    tool.skillId(),
                    id -> new Skill(
                            id,
                            tool.skillName(),
                            tool.description(),
                            List.of(id, tool.name())
                    )
            );
        }

        String rpcUrl = publicUrl + "/a2a";
        return new AgentCard(
                props.name(),
                props.description(),
                rpcUrl,
                "0.1.0",
                "0.3.0",
                new Capabilities(false, false),
                List.of("text"),
                List.of("text"),
                List.copyOf(grouped.values()),
                List.of(new AgentInterface(rpcUrl, "JSONRPC", "1.0"))
        );
    }

    private String trimTrailingSlash(String url) {
        if (url == null || url.isBlank()) {
            return "http://localhost:8080";
        }
        return url.endsWith("/") ? url.substring(0, url.length() - 1) : url;
    }
}
