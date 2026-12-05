package dev.a2a.task;

import dev.a2a.common.BadRequestException;
import dev.a2a.common.ConflictException;
import dev.a2a.common.NotFoundException;
import dev.a2a.common.PageResponse;
import dev.a2a.task.TaskDtos.CreateTaskRequest;
import dev.a2a.task.TaskDtos.TaskResponse;
import dev.a2a.task.TaskDtos.UpdateTaskRequest;
import dev.a2a.task.TaskDtos.UpdateTaskStatusRequest;
import java.util.Objects;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Application service encapsulating Task business rules and optimistic locking.
 */
@Service
public class TaskService {

    static final int MAX_PAGE_SIZE = 100;
    static final int MAX_TITLE_LENGTH = 120;
    static final int MAX_DESCRIPTION_LENGTH = 2000;

    private final TaskRepository taskRepository;

    public TaskService(TaskRepository taskRepository) {
        this.taskRepository = taskRepository;
    }

    @Transactional(readOnly = true)
    public PageResponse<TaskResponse> list(
            TaskStatus status,
            TaskPriority priority,
            String query,
            int page,
            int size
    ) {
        if (page < 0) {
            throw new BadRequestException("Page index must not be negative.");
        }
        if (size < 1 || size > MAX_PAGE_SIZE) {
            throw new BadRequestException("Page size must be between 1 and " + MAX_PAGE_SIZE + ".");
        }
        Pageable pageable = PageRequest.of(page, size, Sort.by(Sort.Direction.DESC, "createdAt"));
        Page<TaskResponse> result = taskRepository
                .findAll(TaskSpecs.filterBy(status, priority, query), pageable)
                .map(TaskResponse::from);
        return PageResponse.from(result);
    }

    @Transactional(readOnly = true)
    public TaskResponse getById(UUID id) {
        return TaskResponse.from(findTaskOrThrow(id));
    }

    @Transactional
    public TaskResponse create(CreateTaskRequest request) {
        if (request == null) {
            throw new BadRequestException("Request body is required.");
        }
        String title = normalizeRequiredTitle(request.title());
        String description = normalizeOptionalDescription(request.description());
        TaskPriority priority = request.priority() != null ? request.priority() : TaskPriority.MEDIUM;

        Task task = new Task(title, description, TaskStatus.TODO, priority, request.dueDate());
        return TaskResponse.from(taskRepository.save(task));
    }

    @Transactional
    public TaskResponse update(UUID id, UpdateTaskRequest request) {
        if (request == null) {
            throw new BadRequestException("Request body is required.");
        }
        Task task = findTaskOrThrow(id);
        verifyExpectedVersion(task, request.version());

        task.setTitle(normalizeRequiredTitle(request.title()));
        task.setDescription(normalizeOptionalDescription(request.description()));
        task.setStatus(requireNonNull(request.status(), "Status is required."));
        task.setPriority(requireNonNull(request.priority(), "Priority is required."));
        task.setDueDate(request.dueDate());

        Task saved = taskRepository.save(task);
        taskRepository.flush();
        return TaskResponse.from(saved);
    }

    @Transactional
    public TaskResponse updateStatus(UUID id, UpdateTaskStatusRequest request) {
        if (request == null) {
            throw new BadRequestException("Request body is required.");
        }
        Task task = findTaskOrThrow(id);
        verifyExpectedVersion(task, request.version());

        task.setStatus(requireNonNull(request.status(), "Status is required."));
        Task saved = taskRepository.save(task);
        taskRepository.flush();
        return TaskResponse.from(saved);
    }

    @Transactional
    public void delete(UUID id) {
        Task task = findTaskOrThrow(id);
        taskRepository.delete(task);
    }

    @Transactional
    public void deleteIfVersion(UUID id, Long expectedVersion) {
        Task task = findTaskOrThrow(id);
        verifyExpectedVersion(task, expectedVersion);
        taskRepository.delete(task);
    }

    private Task findTaskOrThrow(UUID id) {
        if (id == null) {
            throw new BadRequestException("Task ID is required.");
        }
        return taskRepository.findById(id)
                .orElseThrow(() -> new NotFoundException("Task not found: " + id));
    }

    private void verifyExpectedVersion(Task task, Long expectedVersion) {
        if (expectedVersion == null || expectedVersion < 0) {
            throw new BadRequestException("Valid version is required.");
        }
        if (!Objects.equals(task.getVersion(), expectedVersion)) {
            throw new ConflictException(
                    "Task version conflict: expected " + expectedVersion + " but current is " + task.getVersion()
            );
        }
    }

    private String normalizeRequiredTitle(String rawTitle) {
        if (rawTitle == null || rawTitle.trim().isEmpty()) {
            throw new BadRequestException("Title is required.");
        }
        String trimmed = rawTitle.trim();
        if (trimmed.length() > MAX_TITLE_LENGTH) {
            throw new BadRequestException("Title must not exceed " + MAX_TITLE_LENGTH + " characters.");
        }
        return trimmed;
    }

    private String normalizeOptionalDescription(String rawDescription) {
        if (rawDescription == null) {
            return null;
        }
        String trimmed = rawDescription.trim();
        if (trimmed.isEmpty()) {
            return null;
        }
        if (trimmed.length() > MAX_DESCRIPTION_LENGTH) {
            throw new BadRequestException("Description must not exceed " + MAX_DESCRIPTION_LENGTH + " characters.");
        }
        return trimmed;
    }

    private <T> T requireNonNull(T value, String message) {
        if (value == null) {
            throw new BadRequestException(message);
        }
        return value;
    }
}
