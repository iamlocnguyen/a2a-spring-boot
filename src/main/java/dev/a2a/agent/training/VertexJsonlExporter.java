package dev.a2a.agent.training;

import dev.a2a.agent.store.ConversationMessage;
import dev.a2a.agent.store.ConversationMessage.Role;
import java.util.List;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * Formats curated text-only conversations into strict Vertex AI Gemini Supervised Fine-Tuning JSONL lines.
 */
@Component
public class VertexJsonlExporter {

    private final JsonMapper json;

    public VertexJsonlExporter(JsonMapper json) {
        this.json = json;
    }

    public String toJsonLine(String systemInstruction, List<ConversationMessage> turns) {
        ObjectNode root = json.createObjectNode();
        if (systemInstruction != null && !systemInstruction.isBlank()) {
            root.putObject("systemInstruction")
                    .putArray("parts")
                    .addObject()
                    .put("text", systemInstruction.trim());
        }
        ArrayNode contents = root.putArray("contents");
        for (ConversationMessage msg : turns) {
            String role = msg.getRole() == Role.USER ? "user" : "model";
            contents.addObject()
                    .put("role", role)
                    .putArray("parts")
                    .addObject()
                    .put("text", msg.getContent());
        }
        return json.writeValueAsString(root);
    }
}
