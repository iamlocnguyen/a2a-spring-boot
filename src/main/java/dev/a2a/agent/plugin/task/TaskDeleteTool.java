package dev.a2a.agent.plugin.task;

import dev.a2a.agent.tool.AgentTool;
import dev.a2a.agent.tool.Risk;
import dev.a2a.agent.tool.ToolContext;
import dev.a2a.agent.tool.ToolDefinition;
import dev.a2a.task.TaskDtos.TaskResponse;
import dev.a2a.task.TaskService;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * Sample plugin tool: deletes a task only when confirmed=true and version matches (opt-in via config).
 */
@Component
@ConditionalOnProperty(name = "app.agent.plugins.task.write-enabled", havingValue = "true")
public class TaskDeleteTool implements AgentTool<TaskDeleteTool.Args> {

    public record Args(
            @NotNull UUID id,
            @NotNull @PositiveOrZero Long version,
            Boolean confirmed
    ) {}

    private final TaskService taskService;

    public TaskDeleteTool(TaskService taskService) {
        this.taskService = taskService;
    }

    @Override
    public ToolDefinition definition() {
        return new ToolDefinition(
                "task_delete",
                "Delete a task by UUID and version. Always ask the user for confirmation first, then call with confirmed=true.",
                Map.of(
                        "type", "object",
                        "properties", Map.of(
                                "id", Map.of("type", "string"),
                                "version", Map.of("type", "integer"),
                                "confirmed", Map.of("type", "boolean", "description", "Must be true only after user explicitly confirms deletion")
                        ),
                        "required", List.of("id", "version")
                ),
                "tasks",
                "Task Management",
                Risk.DESTRUCTIVE
        );
    }

    @Override
    public Class<Args> argsType() {
        return Args.class;
    }

    @Override
    public Object execute(Args args, ToolContext ctx) {
        if (!Boolean.TRUE.equals(args.confirmed())) {
            TaskResponse task = taskService.getById(args.id());
            return Map.of(
                    "status", "CONFIRMATION_REQUIRED",
                    "message", "Ask the user to confirm deleting task '" + task.title() + "' before calling task_delete with confirmed=true.",
                    "task", task
            );
        }
        taskService.deleteIfVersion(args.id(), args.version());
        return Map.of("deleted", true, "id", args.id().toString());
    }
}
