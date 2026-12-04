package dev.a2a.agent.tool;

import java.util.UUID;

/**
 * Execution context passed to every AgentTool invocation.
 */
public record ToolContext(Channel channel, UUID conversationId, RunState runState) {

    public ToolContext(Channel channel, UUID conversationId) {
        this(channel, conversationId, new RunState());
    }
}
