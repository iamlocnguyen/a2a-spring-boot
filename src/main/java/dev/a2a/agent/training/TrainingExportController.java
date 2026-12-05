package dev.a2a.agent.training;

import dev.a2a.agent.training.TrainingExportService.CurationView;
import dev.a2a.agent.training.TrainingExportService.ExportPreview;
import dev.a2a.agent.training.TrainingExportService.ExportResult;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Size;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * Administrative endpoints for opt-in Vertex AI SFT curation and JSONL dataset export.
 */
@RestController
@RequestMapping("/api/agent/training")
public class TrainingExportController {

    private static final MediaType NDJSON = new MediaType("application", "x-ndjson", StandardCharsets.UTF_8);

    public record ExportRequest(
            @Size(max = 2000, message = "System instruction must not exceed 2000 characters.")
            String systemInstruction,
            @Min(value = 1, message = "Limit must be at least 1.")
            @Max(value = 500, message = "Limit must not exceed 500.")
            Integer limit
    ) {}

    private final TrainingExportService trainingService;

    public TrainingExportController(TrainingExportService trainingService) {
        this.trainingService = trainingService;
    }

    @GetMapping("/curations")
    public List<CurationView> listCurations() {
        return trainingService.listCurations();
    }

    @PutMapping("/curations/{conversationId}")
    public CurationView approve(@PathVariable UUID conversationId) {
        return trainingService.approve(conversationId);
    }

    @DeleteMapping("/curations/{conversationId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void unapprove(@PathVariable UUID conversationId) {
        trainingService.unapprove(conversationId);
    }

    @PostMapping("/exports/preview")
    public ExportPreview preview(@Valid @RequestBody ExportRequest request) {
        return trainingService.preview(request.systemInstruction(), request.limit());
    }

    @PostMapping("/exports")
    public ResponseEntity<byte[]> exportJsonl(@Valid @RequestBody ExportRequest request) {
        ExportResult result = trainingService.exportJsonl(request.systemInstruction(), request.limit());
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(NDJSON);
        headers.setContentDisposition(ContentDisposition.attachment().filename("vertex-sft-dataset.jsonl").build());
        headers.add("X-Export-Accepted", String.valueOf(result.exportedCount()));
        headers.add("X-Export-Rejected", String.valueOf(result.rejectedCount()));
        headers.add("X-Export-Truncated", String.valueOf(result.truncatedByLimit()));
        return new ResponseEntity<>(result.jsonl().getBytes(StandardCharsets.UTF_8), headers, HttpStatus.OK);
    }
}
