package dev.a2a.task;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.options;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import dev.a2a.common.ApiExceptionHandler;
import dev.a2a.common.BadRequestException;
import dev.a2a.common.ConflictException;
import dev.a2a.common.NotFoundException;
import dev.a2a.common.PageResponse;
import dev.a2a.config.CorsConfig;
import dev.a2a.task.TaskDtos.CreateTaskRequest;
import dev.a2a.task.TaskDtos.TaskResponse;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.json.JsonMapper;

@WebMvcTest(TaskController.class)
@Import({ApiExceptionHandler.class, CorsConfig.class})
class TaskControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JsonMapper jsonMapper;

    @MockitoBean
    private TaskService taskService;

    @Test
    void create_validPayload_returns201AndLocation() throws Exception {
        UUID id = UUID.randomUUID();
        TaskResponse created = sampleResponse(id, "Deploy PostgreSQL", 0L);
        when(taskService.create(any(CreateTaskRequest.class))).thenReturn(created);

        String body = jsonMapper.writeValueAsString(
                new CreateTaskRequest("Deploy PostgreSQL", "Setup V1 migration", TaskPriority.HIGH, LocalDate.of(2026, 12, 10))
        );

        mockMvc.perform(post("/api/tasks")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isCreated())
                .andExpect(header().string("Location", containsString("/api/tasks/" + id)))
                .andExpect(jsonPath("$.id").value(id.toString()))
                .andExpect(jsonPath("$.title").value("Deploy PostgreSQL"));
    }

    @Test
    void create_s1MissingBlankWrongTypeAndExtraFields_return400WithoutCallingService() throws Exception {
        // Missing title
        mockMvc.perform(post("/api/tasks")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"priority\":\"HIGH\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors.title").exists());

        // Blank whitespace title
        mockMvc.perform(post("/api/tasks")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"   \"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors.title").exists());

        // Empty body
        mockMvc.perform(post("/api/tasks")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(""))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.title").value("Invalid Request Body"));

        // Invalid enum value
        mockMvc.perform(post("/api/tasks")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"Valid\",\"priority\":\"CRITICAL\"}"))
                .andExpect(status().isBadRequest());

        // Mass assignment / unknown field rejected
        mockMvc.perform(post("/api/tasks")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"Valid\",\"isAdmin\":true}"))
                .andExpect(status().isBadRequest())
                .andExpect(content().string(not(containsString("UnrecognizedPropertyException"))));

        verifyNoInteractions(taskService);
    }

    @Test
    void s2BoundaryAndFormatValidation_return400() throws Exception {
        // Invalid UUID path
        mockMvc.perform(get("/api/tasks/not-a-uuid"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.title").value("Invalid Parameter"));

        // Invalid query enum
        mockMvc.perform(get("/api/tasks").param("status", "ARCHIVED"))
                .andExpect(status().isBadRequest());

        // Title max+1 (121 chars)
        mockMvc.perform(post("/api/tasks")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"" + "a".repeat(121) + "\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors.title").exists());

        // Description max+1 (2001 chars)
        mockMvc.perform(post("/api/tasks")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"Valid\",\"description\":\"" + "b".repeat(2001) + "\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors.description").exists());

        // Non-existent calendar date (30/02)
        mockMvc.perform(post("/api/tasks")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"Valid\",\"dueDate\":\"2026-02-30\"}"))
                .andExpect(status().isBadRequest());

        verifyNoInteractions(taskService);

        // Negative page forwarded to service validation
        when(taskService.list(null, null, null, -1, 20))
                .thenThrow(new BadRequestException("Page index must not be negative."));
        mockMvc.perform(get("/api/tasks").param("page", "-1"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail").value("Page index must not be negative."));
    }

    @Test
    void s3XssAndSqlInjectionStrings_areHandledAsJsonData() throws Exception {
        UUID id = UUID.randomUUID();
        String xssTitle = "<script>alert(1)</script> ' OR 1=1--";
        when(taskService.create(any(CreateTaskRequest.class))).thenReturn(sampleResponse(id, xssTitle, 0L));

        String payload = jsonMapper.writeValueAsString(new CreateTaskRequest(xssTitle, null, TaskPriority.LOW, null));
        mockMvc.perform(post("/api/tasks")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isCreated())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.title").value(xssTitle));
    }

    @Test
    void s6AndS7NotFoundAndConflict_return404And409() throws Exception {
        UUID id = UUID.randomUUID();
        when(taskService.getById(id)).thenThrow(new NotFoundException("Task not found: " + id));
        mockMvc.perform(get("/api/tasks/{id}", id))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.title").value("Resource Not Found"));

        when(taskService.updateStatus(eq(id), any()))
                .thenThrow(new ConflictException("Task version conflict"));
        mockMvc.perform(patch("/api/tasks/{id}/status", id)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"DONE\",\"version\":0}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.title").value("Conflict"));
    }

    @Test
    void s8AndS9DatabaseAndUnexpectedErrors_doNotLeakInternals() throws Exception {
        when(taskService.list(null, null, null, 0, 20))
                .thenThrow(new DataAccessResourceFailureException("FATAL: password authentication failed for jdbc:postgresql://localhost:5432/a2a_dev"));

        mockMvc.perform(get("/api/tasks"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.detail").value("Database service is temporarily unavailable."))
                .andExpect(content().string(not(containsString("jdbc:postgresql"))))
                .andExpect(content().string(not(containsString("password"))));

        UUID id = UUID.randomUUID();
        doThrow(new IllegalStateException("SECRET_SQL_STATE_INTERNAL"))
                .when(taskService).delete(id);

        mockMvc.perform(delete("/api/tasks/{id}", id))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.detail").value("An unexpected internal error occurred."))
                .andExpect(content().string(not(containsString("SECRET_SQL_STATE_INTERNAL"))));
    }

    @Test
    void s10Cors_allowsConfiguredOriginAndRejectsForeignOrigin() throws Exception {
        when(taskService.list(null, null, null, 0, 20))
                .thenReturn(new PageResponse<>(List.of(), 0, 20, 0, 0, true, true));

        mockMvc.perform(options("/api/tasks")
                        .header("Origin", "http://localhost:5173")
                        .header("Access-Control-Request-Method", "GET"))
                .andExpect(status().isOk())
                .andExpect(header().string("Access-Control-Allow-Origin", "http://localhost:5173"));

        mockMvc.perform(options("/api/tasks")
                        .header("Origin", "https://evil.example")
                        .header("Access-Control-Request-Method", "GET"))
                .andExpect(status().isForbidden())
                .andExpect(header().doesNotExist("Access-Control-Allow-Origin"));
    }

    @Test
    void putAndDelete_validPayloads_return200And204() throws Exception {
        UUID id = UUID.randomUUID();
        when(taskService.update(eq(id), any())).thenReturn(sampleResponse(id, "Updated", 1L));

        mockMvc.perform(put("/api/tasks/{id}", id)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"Updated\",\"description\":null,\"status\":\"DONE\",\"priority\":\"MEDIUM\",\"dueDate\":null,\"version\":0}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.version").value(1));

        mockMvc.perform(delete("/api/tasks/{id}", id))
                .andExpect(status().isNoContent());
        verify(taskService).delete(id);
    }

    private TaskResponse sampleResponse(UUID id, String title, Long version) {
        return new TaskResponse(
                id,
                title,
                "Setup V1 migration",
                TaskStatus.TODO,
                TaskPriority.HIGH,
                LocalDate.of(2026, 12, 10),
                version,
                Instant.now(),
                Instant.now()
        );
    }
}
