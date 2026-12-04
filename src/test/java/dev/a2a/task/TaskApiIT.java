package dev.a2a.task;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import dev.a2a.task.TaskDtos.TaskResponse;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import tools.jackson.databind.json.JsonMapper;

/**
 * Full-stack integration test running against real PostgreSQL with JPA schema management.
 * Executed in Maven verify phase via Failsafe (*IT.java).
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class TaskApiIT {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JsonMapper jsonMapper;

    @Autowired
    private TaskRepository taskRepository;

    @BeforeEach
    void cleanDatabase() {
        taskRepository.deleteAll();
    }

    @Test
    void fullCrudLifecycleAndOptimisticLocking_onPostgreSQL() throws Exception {
        // Create
        MvcResult createResult = mockMvc.perform(post("/api/tasks")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"  PostgreSQL 100%  \",\"description\":\"Verify Flyway\",\"priority\":\"HIGH\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.version").value(0))
                .andReturn();

        TaskResponse created = jsonMapper.readValue(
                createResult.getResponse().getContentAsString(),
                TaskResponse.class
        );

        // Search safely with LIKE wildcard % (escaped)
        mockMvc.perform(get("/api/tasks").param("q", "100%"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(1));

        mockMvc.perform(get("/api/tasks").param("q", "%_nonexistent_%"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(0));

        // Invalid input does not insert extra row
        mockMvc.perform(post("/api/tasks")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"   \"}"))
                .andExpect(status().isBadRequest());
        assertThat(taskRepository.count()).isEqualTo(1);

        // Update succeeds & increments version
        mockMvc.perform(put("/api/tasks/{id}", created.id())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"Updated PG\",\"description\":null,\"status\":\"IN_PROGRESS\",\"priority\":\"MEDIUM\",\"dueDate\":null,\"version\":0}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.version").value(1));

        // Stale version update returns 409 and does NOT overwrite DB
        mockMvc.perform(patch("/api/tasks/{id}/status", created.id())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"DONE\",\"version\":0}"))
                .andExpect(status().isConflict());
        assertThat(taskRepository.findById(created.id()).orElseThrow().getStatus())
                .isEqualTo(TaskStatus.IN_PROGRESS);

        // Delete & verify 404 afterwards
        mockMvc.perform(delete("/api/tasks/{id}", created.id()))
                .andExpect(status().isNoContent());
        mockMvc.perform(get("/api/tasks/{id}", created.id()))
                .andExpect(status().isNotFound());
    }
}
