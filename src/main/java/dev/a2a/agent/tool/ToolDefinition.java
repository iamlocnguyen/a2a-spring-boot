package dev.a2a.agent.tool;

import java.util.Map;

/**
 * Metadata and JSON Schema definition describing a tool/skill to both LLMs and the A2A Agent Card.
 */
public record ToolDefinition(
        String name,
        String description,
        Map<String, Object> parameters,
        String skillId,
        String skillName,
        Risk risk,
        boolean localOnly
) {

    public ToolDefinition(
            String name,
            String description,
            Map<String, Object> parameters,
            String skillId,
            String skillName,
            Risk risk
    ) {
        this(name, description, parameters, skillId, skillName, risk, false);
    }
}
