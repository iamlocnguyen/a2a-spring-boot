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
 * so any newly plugged-in AgentTool allowed on Channel.A2A appears automatically.
 */
@Service
public class A2aCardService {

    public record Capabilities(boolean streaming, boolean pushNotifications) {}

    public record Skill(String id, String name, String description, List<String> tags) {}

    public record AgentCard(
            String name,
            String description,
            String url,
            String version,
            String protocolVersion,
            Capabilities capabilities,
            List<String> defaultInputModes,
            List<String> defaultOutputModes,
            List<Skill> skills
    ) {}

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

        return new AgentCard(
                props.name(),
                props.description(),
                publicUrl + "/a2a",
                "0.1.0",
                "0.3.0",
                new Capabilities(false, false),
                List.of("text"),
                List.of("text"),
                List.copyOf(grouped.values())
        );
    }

    private String trimTrailingSlash(String url) {
        if (url == null || url.isBlank()) {
            return "http://localhost:8080";
        }
        return url.endsWith("/") ? url.substring(0, url.length() - 1) : url;
    }
}
