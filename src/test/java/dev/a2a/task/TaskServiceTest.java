package dev.a2a.task;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import dev.a2a.common.BadRequestException;
import dev.a2a.common.ConflictException;
import dev.a2a.common.NotFoundException;
import dev.a2a.common.PageResponse;
import dev.a2a.task.TaskDtos.CreateTaskRequest;
import dev.a2a.task.TaskDtos.TaskResponse;
import dev.a2a.task.TaskDtos.UpdateTaskRequest;
import dev.a2a.task.TaskDtos.UpdateTaskStatusRequest;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;

@ExtendWith(MockitoExtension.class)
class TaskServiceTest {

    @Mock
    private TaskRepository taskRepository;

    @InjectMocks
    private TaskService taskService;

    @Test
    void create_validRequest_trimsAndDefaultsPriorityAndStatus() {
        UUID id = UUID.randomUUID();
        when(taskRepository.save(any(Task.class))).thenAnswer(inv -> {
            Task saved = inv.getArgument(0);
            saved.setId(id);
            saved.setVersion(0L);
            saved.setCreatedAt(Instant.now());
            saved.setUpdatedAt(Instant.now());
            return saved;
        });

        TaskResponse response = taskService.create(
                new CreateTaskRequest("  Viết báo cáo tuần 🚀  ", "   ", null, LocalDate.of(2026, 12, 1))
        );

        ArgumentCaptor<Task> captor = ArgumentCaptor.forClass(Task.class);
        verify(taskRepository).save(captor.capture());
        assertThat(captor.getValue().getTitle()).isEqualTo("Viết báo cáo tuần 🚀");
        assertThat(captor.getValue().getDescription()).isNull();
        assertThat(captor.getValue().getStatus()).isEqualTo(TaskStatus.TODO);
        assertThat(captor.getValue().getPriority()).isEqualTo(TaskPriority.MEDIUM);
        assertThat(response.id()).isEqualTo(id);
    }

    @Test
    void create_boundaryTitleLengths_succeedAt1And120() {
        when(taskRepository.save(any(Task.class))).thenAnswer(inv -> inv.getArgument(0));

        TaskResponse min = taskService.create(new CreateTaskRequest("A", null, TaskPriority.LOW, null));
        String max120 = "x".repeat(120);
        TaskResponse max = taskService.create(new CreateTaskRequest(max120, "d".repeat(2000), TaskPriority.HIGH, null));

        assertThat(min.title()).isEqualTo("A");
        assertThat(max.title()).hasSize(120);
        assertThat(max.description()).hasSize(2000);
    }

    @Test
    void create_invalidInputs_throwBadRequestWithoutSaving() {
        assertThatThrownBy(() -> taskService.create(null))
                .isInstanceOf(BadRequestException.class);
        assertThatThrownBy(() -> taskService.create(new CreateTaskRequest(null, null, null, null)))
                .isInstanceOf(BadRequestException.class);
        assertThatThrownBy(() -> taskService.create(new CreateTaskRequest("   \t\n  ", null, null, null)))
                .isInstanceOf(BadRequestException.class);
        assertThatThrownBy(() -> taskService.create(new CreateTaskRequest("x".repeat(121), null, null, null)))
                .isInstanceOf(BadRequestException.class);
        assertThatThrownBy(() -> taskService.create(new CreateTaskRequest("Valid", "d".repeat(2001), null, null)))
                .isInstanceOf(BadRequestException.class);

        verify(taskRepository, never()).save(any());
    }

    @Test
    void list_validAndBoundaryPagination_returnsMappedPage() {
        Task task = sampleTask(UUID.randomUUID(), 0L);
        when(taskRepository.findAll(any(Specification.class), any(Pageable.class)))
                .thenReturn(new PageImpl<>(List.of(task)));

        PageResponse<TaskResponse> response = taskService.list(TaskStatus.TODO, TaskPriority.HIGH, "test", 0, 100);

        assertThat(response.content()).hasSize(1);
        assertThat(response.content().getFirst().title()).isEqualTo("Sample Task");
    }

    @Test
    void list_outOfBoundsPagination_throwsBadRequest() {
        assertThatThrownBy(() -> taskService.list(null, null, null, -1, 20))
                .isInstanceOf(BadRequestException.class);
        assertThatThrownBy(() -> taskService.list(null, null, null, 0, 0))
                .isInstanceOf(BadRequestException.class);
        assertThatThrownBy(() -> taskService.list(null, null, null, 0, 101))
                .isInstanceOf(BadRequestException.class);

        verify(taskRepository, never()).findAll(any(Specification.class), any(Pageable.class));
    }

    @Test
    void getById_missingOrNullId_throwsAppropriateException() {
        UUID missingId = UUID.randomUUID();
        when(taskRepository.findById(missingId)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> taskService.getById(null))
                .isInstanceOf(BadRequestException.class);
        assertThatThrownBy(() -> taskService.getById(missingId))
                .isInstanceOf(NotFoundException.class);
    }

    @Test
    void update_matchingVersion_updatesFields() {
        UUID id = UUID.randomUUID();
        Task existing = sampleTask(id, 2L);
        when(taskRepository.findById(id)).thenReturn(Optional.of(existing));
        when(taskRepository.save(any(Task.class))).thenAnswer(inv -> inv.getArgument(0));

        TaskResponse updated = taskService.update(id, new UpdateTaskRequest(
                "  Updated Title  ",
                "  New desc  ",
                TaskStatus.IN_PROGRESS,
                TaskPriority.HIGH,
                LocalDate.of(2026, 12, 15),
                2L
        ));

        assertThat(updated.title()).isEqualTo("Updated Title");
        assertThat(updated.description()).isEqualTo("New desc");
        assertThat(updated.status()).isEqualTo(TaskStatus.IN_PROGRESS);
        assertThat(updated.priority()).isEqualTo(TaskPriority.HIGH);
    }

    @Test
    void update_staleVersionOrNullRequiredFields_throwsWithoutSaving() {
        UUID id = UUID.randomUUID();
        Task existing = sampleTask(id, 3L);
        when(taskRepository.findById(id)).thenReturn(Optional.of(existing));

        assertThatThrownBy(() -> taskService.update(id, new UpdateTaskRequest(
                "Title", null, TaskStatus.DONE, TaskPriority.LOW, null, 2L
        ))).isInstanceOf(ConflictException.class);

        assertThatThrownBy(() -> taskService.update(id, new UpdateTaskRequest(
                "Title", null, null, TaskPriority.LOW, null, 3L
        ))).isInstanceOf(BadRequestException.class);

        verify(taskRepository, never()).save(any());
    }

    @Test
    void updateStatus_staleVersion_throwsConflictWithoutSaving() {
        UUID id = UUID.randomUUID();
        Task existing = sampleTask(id, 1L);
        when(taskRepository.findById(id)).thenReturn(Optional.of(existing));

        assertThatThrownBy(() -> taskService.updateStatus(id, new UpdateTaskStatusRequest(TaskStatus.DONE, 0L)))
                .isInstanceOf(ConflictException.class);
        verify(taskRepository, never()).save(any());
    }

    @Test
    void delete_existingAndMissing_behavesProperly() {
        UUID existingId = UUID.randomUUID();
        UUID missingId = UUID.randomUUID();
        Task existing = sampleTask(existingId, 0L);

        when(taskRepository.findById(existingId)).thenReturn(Optional.of(existing));
        when(taskRepository.findById(missingId)).thenReturn(Optional.empty());

        taskService.delete(existingId);
        verify(taskRepository).delete(eq(existing));

        assertThatThrownBy(() -> taskService.delete(missingId))
                .isInstanceOf(NotFoundException.class);
    }

    private Task sampleTask(UUID id, Long version) {
        Task task = new Task("Sample Task", "Details", TaskStatus.TODO, TaskPriority.MEDIUM, null);
        task.setId(id);
        task.setVersion(version);
        task.setCreatedAt(Instant.now());
        task.setUpdatedAt(Instant.now());
        return task;
    }
}
