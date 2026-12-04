package dev.a2a.agent.plugin.task;

import dev.a2a.agent.tool.AgentTool;
import dev.a2a.agent.tool.Risk;
import dev.a2a.agent.tool.ToolContext;
import dev.a2a.agent.tool.ToolDefinition;
import dev.a2a.task.TaskPriority;
import dev.a2a.task.TaskService;
import dev.a2a.task.TaskStatus;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;

/**
 * Sample plugin tool: lists/filters tasks via TaskService.
 */
@Component
public class TaskListTool implements AgentTool<TaskListTool.Args> {

    public record Args(
            TaskStatus status,
            TaskPriority priority,
            String query,
            @Min(0) Integer page,
            @Min(1) @Max(50) Integer size
    ) {}

    private final TaskService taskService;

    public TaskListTool(TaskService taskService) {
        this.taskService = taskService;
    }

    @Override
    public ToolDefinition definition() {
        return new ToolDefinition(
                "task_list",
                "List tasks with optional filters for status (TODO, IN_PROGRESS, DONE), priority (LOW, MEDIUM, HIGH), and search query.",
                Map.of(
                        "type", "object",
                        "properties", Map.of(
                                "status", Map.of("type", "string", "enum", List.of("TODO", "IN_PROGRESS", "DONE")),
                                "priority", Map.of("type", "string", "enum", List.of("LOW", "MEDIUM", "HIGH")),
                                "query", Map.of("type", "string"),
                                "page", Map.of("type", "integer"),
                                "size", Map.of("type", "integer")
                        ),
                        "required", List.of()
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
        int page = args != null && args.page() != null ? args.page() : 0;
        int size = args != null && args.size() != null ? args.size() : 20;
        return taskService.list(
                args != null ? args.status() : null,
                args != null ? args.priority() : null,
                args != null ? args.query() : null,
                page,
                size
        );
    }
}
