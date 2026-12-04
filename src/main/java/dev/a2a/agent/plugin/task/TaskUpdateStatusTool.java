package dev.a2a.agent.plugin.task;

import dev.a2a.agent.tool.AgentTool;
import dev.a2a.agent.tool.Risk;
import dev.a2a.agent.tool.ToolContext;
import dev.a2a.agent.tool.ToolDefinition;
import dev.a2a.task.TaskDtos.UpdateTaskStatusRequest;
import dev.a2a.task.TaskService;
import dev.a2a.task.TaskStatus;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * Sample plugin tool: updates a task's status with optimistic locking (opt-in via config).
 */
@Component
@ConditionalOnProperty(name = "app.agent.plugins.task.write-enabled", havingValue = "true")
public class TaskUpdateStatusTool implements AgentTool<TaskUpdateStatusTool.Args> {

    public record Args(
            @NotNull UUID id,
            @NotNull TaskStatus status,
            @NotNull @PositiveOrZero Long version
    ) {}

    private final TaskService taskService;

    public TaskUpdateStatusTool(TaskService taskService) {
        this.taskService = taskService;
    }

    @Override
    public ToolDefinition definition() {
        return new ToolDefinition(
                "task_update_status",
                "Update task status (TODO, IN_PROGRESS, DONE). Call task_list or task_get first to obtain the current version.",
                Map.of(
                        "type", "object",
                        "properties", Map.of(
                                "id", Map.of("type", "string"),
                                "status", Map.of("type", "string", "enum", List.of("TODO", "IN_PROGRESS", "DONE")),
                                "version", Map.of("type", "integer")
                        ),
                        "required", List.of("id", "status", "version")
                ),
                "tasks",
                "Task Management",
                Risk.WRITE
        );
    }

    @Override
    public Class<Args> argsType() {
        return Args.class;
    }

    @Override
    public Object execute(Args args, ToolContext ctx) {
        return taskService.updateStatus(args.id(), new UpdateTaskStatusRequest(args.status(), args.version()));
    }
}
