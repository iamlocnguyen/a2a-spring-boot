package dev.a2a.agent.plugin.task;

import dev.a2a.agent.tool.AgentTool;
import dev.a2a.agent.tool.Risk;
import dev.a2a.agent.tool.ToolContext;
import dev.a2a.agent.tool.ToolDefinition;
import dev.a2a.task.TaskDtos.CreateTaskRequest;
import dev.a2a.task.TaskPriority;
import dev.a2a.task.TaskService;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * Sample plugin tool: creates a new task via TaskService (opt-in via config).
 */
@Component
@ConditionalOnProperty(name = "app.agent.plugins.task.write-enabled", havingValue = "true")
public class TaskCreateTool implements AgentTool<TaskCreateTool.Args> {

    public record Args(
            @NotBlank @Size(max = 120) String title,
            @Size(max = 2000) String description,
            TaskPriority priority,
            LocalDate dueDate
    ) {}

    private final TaskService taskService;

    public TaskCreateTool(TaskService taskService) {
        this.taskService = taskService;
    }

    @Override
    public ToolDefinition definition() {
        return new ToolDefinition(
                "task_create",
                "Create a new task with title, optional description, priority (LOW, MEDIUM, HIGH), and optional dueDate (YYYY-MM-DD).",
                Map.of(
                        "type", "object",
                        "properties", Map.of(
                                "title", Map.of("type", "string"),
                                "description", Map.of("type", "string"),
                                "priority", Map.of("type", "string", "enum", List.of("LOW", "MEDIUM", "HIGH")),
                                "dueDate", Map.of("type", "string", "description", "ISO date YYYY-MM-DD")
                        ),
                        "required", List.of("title")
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
        return taskService.create(new CreateTaskRequest(
                args.title(),
                args.description(),
                args.priority(),
                args.dueDate()
        ));
    }
}
