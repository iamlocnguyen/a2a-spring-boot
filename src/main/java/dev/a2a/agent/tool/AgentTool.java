package dev.a2a.agent.tool;

/**
 * Plugin contract for any capability exposed to the Personal Agent Framework.
 * Implementing classes registered as Spring beans are automatically discovered by ToolRegistry.
 */
public interface AgentTool<A> {

    ToolDefinition definition();

    Class<A> argsType();

    Object execute(A args, ToolContext ctx);
}
