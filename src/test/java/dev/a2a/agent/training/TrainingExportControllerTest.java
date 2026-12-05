package dev.a2a.agent.training;

import static org.hamcrest.Matchers.containsString;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import dev.a2a.agent.training.TrainingExportService.CurationView;
import dev.a2a.agent.training.TrainingExportService.ExportPreview;
import dev.a2a.agent.training.TrainingExportService.ExportResult;
import dev.a2a.common.ApiExceptionHandler;
import dev.a2a.common.ConflictException;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

@WebMvcTest(TrainingExportController.class)
@Import(ApiExceptionHandler.class)
class TrainingExportControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private TrainingExportService trainingService;

    @Test
    void curationPreviewAndExportEndpoints_workAndRejectInvalidPayloads() throws Exception {
        UUID convId = UUID.randomUUID();
        when(trainingService.listCurations()).thenReturn(List.of(
                new CurationView(convId, "hash123", Instant.now(), true)
        ));
        when(trainingService.approve(convId)).thenReturn(
                new CurationView(convId, "hash123", Instant.now(), true)
        );
        when(trainingService.preview("Be concise", 10)).thenReturn(
                new ExportPreview(1, 0, Map.of(), 120L, false)
        );
        when(trainingService.exportJsonl("Be concise", 10)).thenReturn(
                new ExportResult("{\"contents\":[]}\n", 1, 0, false)
        );

        mockMvc.perform(get("/api/agent/training/curations"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].eligible").value(true));

        mockMvc.perform(put("/api/agent/training/curations/" + convId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.conversationId").value(convId.toString()));

        mockMvc.perform(post("/api/agent/training/exports/preview")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"systemInstruction\":\"Be concise\",\"limit\":10}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.acceptedCount").value(1));

        mockMvc.perform(post("/api/agent/training/exports")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"systemInstruction\":\"Be concise\",\"limit\":10}"))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Type", containsString("application/x-ndjson")))
                .andExpect(header().string("X-Export-Accepted", "1"))
                .andExpect(content().string("{\"contents\":[]}\n"));

        mockMvc.perform(delete("/api/agent/training/curations/" + convId))
                .andExpect(status().isNoContent());
    }

    @Test
    void rejectsUnknownFieldsOutOfBoundsLimitAndDisabledExport() throws Exception {
        mockMvc.perform(post("/api/agent/training/exports/preview")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"limit\":0}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors.limit").exists());

        mockMvc.perform(post("/api/agent/training/exports")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"limit\":10,\"extra\":\"bad\"}"))
                .andExpect(status().isBadRequest());

        verifyNoInteractions(trainingService);

        when(trainingService.exportJsonl(any(), any()))
                .thenThrow(new ConflictException("Training dataset export is disabled."));
        mockMvc.perform(post("/api/agent/training/exports")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"limit\":10}"))
                .andExpect(status().isConflict());
    }
}
