package dev.a2a.agent.plugin.task;

import dev.a2a.agent.tool.AgentTool;
import dev.a2a.agent.tool.Risk;
import dev.a2a.agent.tool.ToolContext;
import dev.a2a.agent.tool.ToolDefinition;
import dev.a2a.task.TaskService;
import jakarta.validation.constraints.NotNull;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Component;

/**
 * Sample plugin tool: fetches a single task by UUID.
 */
@Component
public class TaskGetTool implements AgentTool<TaskGetTool.Args> {

    public record Args(@NotNull UUID id) {}

    private final TaskService taskService;

    public TaskGetTool(TaskService taskService) {
        this.taskService = taskService;
    }

    @Override
    public ToolDefinition definition() {
        return new ToolDefinition(
                "task_get",
                "Get full details and current version of a task by its UUID.",
                Map.of(
                        "type", "object",
                        "properties", Map.of(
                                "id", Map.of("type", "string", "description", "Task UUID")
                        ),
                        "required", List.of("id")
                ),
                "tasks",
                "Task Management",
                Risk.READ
        );
    }

    @Override
    public Class<Args> argsType() {
        return Args.class;
    }

    @Override
    public Object execute(Args args, ToolContext ctx) {
        return taskService.getById(args.id());
    }
}
