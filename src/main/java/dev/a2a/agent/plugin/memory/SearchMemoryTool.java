package dev.a2a.agent.plugin.memory;

import dev.a2a.agent.store.MemoryService;
import dev.a2a.agent.tool.AgentTool;
import dev.a2a.agent.tool.Risk;
import dev.a2a.agent.tool.ToolContext;
import dev.a2a.agent.tool.ToolDefinition;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;

/**
 * Built-in tool allowing the agent to search saved personal memories.
 */
@Component
public class SearchMemoryTool implements AgentTool<SearchMemoryTool.Args> {

    public record Args(@Size(max = 200) String query) {}

    private final MemoryService memoryService;

    public SearchMemoryTool(MemoryService memoryService) {
        this.memoryService = memoryService;
    }

    @Override
    public ToolDefinition definition() {
        return new ToolDefinition(
                "memory_search",
                "Search personal memories by keyword, or list recent memories if query is omitted.",
                Map.of(
                        "type", "object",
                        "properties", Map.of(
                                "query", Map.of("type", "string", "description", "Optional keyword to search memories")
                        ),
                        "required", List.of()
                ),
                "memory",
                "Personal Memory",
                Risk.READ
        );
    }

    @Override
    public Class<Args> argsType() {
        return Args.class;
    }

    @Override
    public Object execute(Args args, ToolContext ctx) {
        return Map.of("memories", memoryService.search(args != null ? args.query() : null));
    }
}
