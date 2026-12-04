package dev.a2a.agent.plugin.memory;

import dev.a2a.agent.store.MemoryService;
import dev.a2a.agent.tool.AgentTool;
import dev.a2a.agent.tool.Risk;
import dev.a2a.agent.tool.ToolContext;
import dev.a2a.agent.tool.ToolDefinition;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;

/**
 * Built-in tool allowing the agent to persist personal facts or preferences.
 */
@Component
public class SaveMemoryTool implements AgentTool<SaveMemoryTool.Args> {

    public record Args(
            @Size(max = 64) String category,
            @NotBlank @Size(max = 2000) String content
    ) {}

    private final MemoryService memoryService;

    public SaveMemoryTool(MemoryService memoryService) {
        this.memoryService = memoryService;
    }

    @Override
    public ToolDefinition definition() {
        return new ToolDefinition(
                "memory_save",
                "Save a personal fact, preference, or note that the user wants remembered long-term.",
                Map.of(
                        "type", "object",
                        "properties", Map.of(
                                "category", Map.of("type", "string", "description", "Short category like preference, profile, or note"),
                                "content", Map.of("type", "string", "description", "Fact or preference to remember")
                        ),
                        "required", List.of("content")
                ),
                "memory",
                "Personal Memory",
                Risk.WRITE
        );
    }

    @Override
    public Class<Args> argsType() {
        return Args.class;
    }

    @Override
    public Object execute(Args args, ToolContext ctx) {
        return memoryService.save(args.category(), args.content());
    }
}
