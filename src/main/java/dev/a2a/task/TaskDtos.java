package dev.a2a.task;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/**
 * Request and response DTO contracts for Task API endpoints.
 */
public final class TaskDtos {

    private TaskDtos() {
    }

    public record CreateTaskRequest(
            @NotBlank(message = "Title is required")
            @Size(min = 1, max = 120, message = "Title must be between 1 and 120 characters")
            String title,
            @Size(max = 2000, message = "Description must not exceed 2000 characters")
            String description,
            TaskPriority priority,
            LocalDate dueDate
    ) {
    }

    public record UpdateTaskRequest(
            @NotBlank(message = "Title is required")
            @Size(min = 1, max = 120, message = "Title must be between 1 and 120 characters")
            String title,
            @Size(max = 2000, message = "Description must not exceed 2000 characters")
            String description,
            @NotNull(message = "Status is required")
            TaskStatus status,
            @NotNull(message = "Priority is required")
            TaskPriority priority,
            LocalDate dueDate,
            @NotNull(message = "Version is required")
            @Min(value = 0, message = "Version must be non-negative")
            Long version
    ) {
    }

    public record UpdateTaskStatusRequest(
            @NotNull(message = "Status is required")
            TaskStatus status,
            @NotNull(message = "Version is required")
            @Min(value = 0, message = "Version must be non-negative")
            Long version
    ) {
    }

    public record TaskResponse(
            UUID id,
            String title,
            String description,
            TaskStatus status,
            TaskPriority priority,
            LocalDate dueDate,
            Long version,
            Instant createdAt,
            Instant updatedAt
    ) {
        public static TaskResponse from(Task task) {
            return new TaskResponse(
                    task.getId(),
                    task.getTitle(),
                    task.getDescription(),
                    task.getStatus(),
                    task.getPriority(),
                    task.getDueDate(),
                    task.getVersion(),
                    task.getCreatedAt(),
                    task.getUpdatedAt()
            );
        }
    }
}
