package dev.a2a.agent.tool;

import java.util.Set;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Enforces channel-level access control on tools (e.g., restricting A2A inbound callers
 * to explicitly allowed READ-only tools).
 */
@Component
public class ToolPolicy {

    private final Set<String> a2aAllowedTools;

    public ToolPolicy(@Value("${app.a2a.allowed-tools:}") Set<String> a2aAllowedTools) {
        this.a2aAllowedTools = a2aAllowedTools == null ? Set.of() : Set.copyOf(a2aAllowedTools);
    }

    public boolean allows(ToolDefinition definition, Channel channel) {
        if (channel == Channel.LOCAL_UI) {
            return true;
        }
        return !definition.localOnly()
                && definition.risk() == Risk.READ
                && a2aAllowedTools.contains(definition.name());
    }
}
