package dev.a2a.agent.training;

import dev.a2a.agent.memory.VectorCodec;
import dev.a2a.agent.store.Conversation;
import dev.a2a.agent.store.ConversationMessage;
import dev.a2a.agent.store.ConversationMessage.Role;
import dev.a2a.agent.store.ConversationMessageRepository;
import dev.a2a.agent.store.ConversationRepository;
import dev.a2a.agent.tool.Channel;
import dev.a2a.common.BadRequestException;
import dev.a2a.common.ConflictException;
import dev.a2a.common.NotFoundException;
import dev.a2a.common.SensitiveContentScanner;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Curates, validates (fail-closed against taint, non-local channels, tool traces, and secrets),
 * and exports Vertex AI SFT JSONL datasets.
 */
@Service
@EnableConfigurationProperties(TrainingExportProperties.class)
public class TrainingExportService {

    public record CurationView(UUID conversationId, String contentHash, Instant approvedAt, boolean eligible) {}

    public record ExportPreview(
            int acceptedCount,
            int rejectedCount,
            Map<String, Integer> rejectionReasons,
            long estimatedBytes,
            boolean truncatedByLimit
    ) {}

    public record ExportResult(String jsonl, int exportedCount, int rejectedCount, boolean truncatedByLimit) {}

    private final TrainingExportProperties props;
    private final TrainingCurationRepository curations;
    private final ConversationRepository conversations;
    private final ConversationMessageRepository messages;
    private final VertexJsonlExporter exporter;
    private final Clock clock;

    public TrainingExportService(
            TrainingExportProperties props,
            TrainingCurationRepository curations,
            ConversationRepository conversations,
            ConversationMessageRepository messages,
            VertexJsonlExporter exporter,
            Clock clock
    ) {
        this.props = props;
        this.curations = curations;
        this.conversations = conversations;
        this.messages = messages;
        this.exporter = exporter;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public List<CurationView> listCurations() {
        List<TrainingCuration> all = curations.findAllByOrderByApprovedAtAscConversationIdAsc();
        List<CurationView> views = new ArrayList<>(all.size());
        for (TrainingCuration c : all) {
            String reason = evaluateEligibility(c).rejectionReason();
            views.add(new CurationView(c.getConversationId(), c.getContentHash(), c.getApprovedAt(), reason == null));
        }
        return views;
    }

    @Transactional
    public CurationView approve(UUID conversationId) {
        if (conversationId == null) {
            throw new BadRequestException("Conversation ID is required.");
        }
        Conversation conv = conversations.findById(conversationId)
                .orElseThrow(() -> new NotFoundException("Conversation not found: " + conversationId));
        if (conv.getChannel() != Channel.LOCAL_UI) {
            throw new ConflictException("Only LOCAL_UI conversations can be curated for training.");
        }
        if (conv.isTainted()) {
            throw new ConflictException("Tainted conversations cannot be curated for training.");
        }

        List<ConversationMessage> turns = messages.findByConversationIdOrderByCreatedAtAsc(conversationId);
        String turnRejection = validateTurns(turns);
        if (turnRejection != null) {
            throw new BadRequestException("Conversation is not eligible for training export: " + turnRejection);
        }

        String hash = hashTurns(turns);
        Instant now = clock.instant();
        TrainingCuration entity = curations.findById(conversationId)
                .map(existing -> {
                    existing.updateApproval(hash, now);
                    return existing;
                })
                .orElseGet(() -> new TrainingCuration(conversationId, hash));
        TrainingCuration saved = curations.save(entity);
        return new CurationView(saved.getConversationId(), saved.getContentHash(), saved.getApprovedAt(), true);
    }

    @Transactional
    public void unapprove(UUID conversationId) {
        if (conversationId == null) {
            throw new BadRequestException("Conversation ID is required.");
        }
        if (!curations.existsById(conversationId)) {
            throw new NotFoundException("Training curation not found for conversation: " + conversationId);
        }
        curations.deleteById(conversationId);
    }

    @Transactional(readOnly = true)
    public ExportPreview preview(String systemInstruction, Integer requestedLimit) {
        ensureExportEnabled();
        int limit = normalizeLimit(requestedLimit);
        ExportPlan plan = buildExportPlan(systemInstruction, limit);
        return new ExportPreview(
                plan.lines().size(),
                plan.rejectedCount(),
                plan.reasons(),
                plan.totalBytes(),
                plan.truncatedByLimit()
        );
    }

    @Transactional(readOnly = true)
    public ExportResult exportJsonl(String systemInstruction, Integer requestedLimit) {
        ensureExportEnabled();
        int limit = normalizeLimit(requestedLimit);
        ExportPlan plan = buildExportPlan(systemInstruction, limit);
        StringBuilder out = new StringBuilder();
        for (String line : plan.lines()) {
            out.append(line).append('\n');
        }
        return new ExportResult(out.toString(), plan.lines().size(), plan.rejectedCount(), plan.truncatedByLimit());
    }

    private ExportPlan buildExportPlan(String systemInstruction, int limit) {
        if (systemInstruction != null && SensitiveContentScanner.containsSecret(systemInstruction)) {
            throw new BadRequestException("System instruction must not contain secrets or credentials.");
        }
        List<TrainingCuration> all = curations.findAllByOrderByApprovedAtAscConversationIdAsc();
        List<String> lines = new ArrayList<>();
        Map<String, Integer> reasons = new LinkedHashMap<>();
        int rejected = 0;
        long totalBytes = 0L;
        boolean truncated = false;

        for (TrainingCuration curation : all) {
            Evaluation eval = evaluateEligibility(curation);
            if (eval.rejectionReason() != null) {
                rejected++;
                reasons.merge(eval.rejectionReason(), 1, Integer::sum);
                continue;
            }
            String line = exporter.toJsonLine(systemInstruction, eval.turns());
            int lineBytes = line.getBytes(StandardCharsets.UTF_8).length + 1;
            if (lineBytes > props.maxExampleBytes()) {
                rejected++;
                reasons.merge("EXCEEDS_EXAMPLE_BYTES", 1, Integer::sum);
                continue;
            }
            if (lines.size() >= limit || totalBytes + lineBytes > props.maxOutputBytes()) {
                truncated = true;
                break;
            }
            lines.add(line);
            totalBytes += lineBytes;
        }
        return new ExportPlan(lines, rejected, reasons, totalBytes, truncated);
    }

    private Evaluation evaluateEligibility(TrainingCuration curation) {
        Conversation conv = conversations.findById(curation.getConversationId()).orElse(null);
        if (conv == null) {
            return Evaluation.rejected("CONVERSATION_MISSING");
        }
        if (conv.getChannel() != Channel.LOCAL_UI) {
            return Evaluation.rejected("NON_LOCAL_CHANNEL");
        }
        if (conv.isTainted()) {
            return Evaluation.rejected("TAINTED_CONVERSATION");
        }
        List<ConversationMessage> turns = messages.findByConversationIdOrderByCreatedAtAsc(conv.getId());
        String turnRejection = validateTurns(turns);
        if (turnRejection != null) {
            return Evaluation.rejected(turnRejection);
        }
        if (!curation.getContentHash().equals(hashTurns(turns))) {
            return Evaluation.rejected("CONVERSATION_MODIFIED");
        }
        return Evaluation.accepted(turns);
    }

    private String validateTurns(List<ConversationMessage> turns) {
        if (turns == null || turns.size() < 2) {
            return "INVALID_TURNS";
        }
        Role expected = Role.USER;
        for (ConversationMessage msg : turns) {
            if (msg.getRole() != expected) {
                return "INVALID_TURN_ORDER";
            }
            if (msg.getContent() == null || msg.getContent().isBlank()) {
                return "EMPTY_MESSAGE";
            }
            if (msg.getToolTraceJson() != null && !msg.getToolTraceJson().isBlank()) {
                return "HAS_TOOL_TRACE";
            }
            if (SensitiveContentScanner.containsSecret(msg.getContent())) {
                return "CONTAINS_SECRET";
            }
            expected = expected == Role.USER ? Role.ASSISTANT : Role.USER;
        }
        if (expected != Role.USER) {
            return "MUST_END_WITH_MODEL";
        }
        return null;
    }

    static String hashTurns(List<ConversationMessage> turns) {
        StringBuilder sb = new StringBuilder();
        for (ConversationMessage msg : turns) {
            sb.append(msg.getRole().name()).append(':').append(msg.getContent()).append('\n');
        }
        return VectorCodec.sha256Hex(sb.toString());
    }

    private void ensureExportEnabled() {
        if (!props.enabled()) {
            throw new ConflictException(
                    "Training dataset export is disabled. Enable app.agent.training.export.enabled=true to export."
            );
        }
    }

    private int normalizeLimit(Integer requestedLimit) {
        if (requestedLimit == null) {
            return props.maxExamples();
        }
        if (requestedLimit < 1 || requestedLimit > props.maxExamples()) {
            throw new BadRequestException("limit must be between 1 and " + props.maxExamples() + ".");
        }
        return requestedLimit;
    }

    private record Evaluation(List<ConversationMessage> turns, String rejectionReason) {
        static Evaluation accepted(List<ConversationMessage> turns) {
            return new Evaluation(turns, null);
        }

        static Evaluation rejected(String reason) {
            return new Evaluation(List.of(), reason);
        }
    }

    private record ExportPlan(
            List<String> lines,
            int rejectedCount,
            Map<String, Integer> reasons,
            long totalBytes,
            boolean truncatedByLimit
    ) {}
}
