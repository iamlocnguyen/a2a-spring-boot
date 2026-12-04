package dev.a2a.agent.a2a;

import dev.a2a.agent.a2a.A2aCardService.AgentCard;
import dev.a2a.agent.llm.LlmException;
import dev.a2a.agent.runtime.AgentService;
import dev.a2a.agent.runtime.AgentService.ChatResponse;
import dev.a2a.agent.runtime.AgentService.ConversationMessageView;
import dev.a2a.agent.runtime.AgentService.ConversationView;
import dev.a2a.agent.tool.Channel;
import dev.a2a.common.NotFoundException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Exposes the A2A discovery Agent Card and JSON-RPC 2.0 inbound gateway.
 */
@RestController
public class A2aController {

    private final A2aCardService cardService;
    private final AgentService agentService;
    private final JsonMapper json;
    private final String inboundToken;

    public A2aController(
            A2aCardService cardService,
            AgentService agentService,
            JsonMapper json,
            @Value("${app.a2a.inbound-token:}") String inboundToken
    ) {
        this.cardService = cardService;
        this.agentService = agentService;
        this.json = json;
        this.inboundToken = inboundToken == null ? "" : inboundToken.trim();
    }

    @GetMapping({"/.well-known/agent.json", "/.well-known/agent-card.json"})
    public AgentCard agentCard() {
        return cardService.buildCard();
    }

    @PostMapping("/a2a")
    public ResponseEntity<Map<String, Object>> handleJsonRpc(
            @RequestHeader(value = "Authorization", required = false) String authHeader,
            @RequestBody(required = false) String rawBody
    ) {
        if (!isAuthorized(authHeader)) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                    .body(rpcError(null, -32001, "Unauthorized"));
        }
        if (rawBody == null || rawBody.isBlank()) {
            return ResponseEntity.badRequest().body(rpcError(null, -32600, "Invalid Request"));
        }

        JsonNode root;
        try {
            root = json.readTree(rawBody);
        } catch (JacksonException ex) {
            return ResponseEntity.badRequest().body(rpcError(null, -32700, "Parse error"));
        }

        if (!root.isObject()) {
            return ResponseEntity.badRequest().body(rpcError(null, -32600, "Invalid Request"));
        }

        JsonNode idNode = root.get("id");
        Object rpcId = extractRpcId(idNode);
        String jsonrpc = root.path("jsonrpc").asString("");
        String method = root.path("method").asString("");
        JsonNode params = root.path("params");

        if (!"2.0".equals(jsonrpc) || method.isBlank() || !params.isObject()) {
            return ResponseEntity.badRequest().body(rpcError(rpcId, -32600, "Invalid Request"));
        }

        return switch (method) {
            case "message/send", "tasks/send" -> handleSend(rpcId, params);
            case "tasks/get" -> handleGet(rpcId, params);
            default -> ResponseEntity.ok(rpcError(rpcId, -32601, "Method not found: " + method));
        };
    }

    private ResponseEntity<Map<String, Object>> handleSend(Object rpcId, JsonNode params) {
        String text = extractMessageText(params.path("message"));
        if (text == null || text.isBlank()) {
            return ResponseEntity.badRequest().body(rpcError(rpcId, -32602, "Invalid params: message text is required"));
        }

        UUID conversationId = null;
        String rawContextId = params.path("contextId").asString("");
        if (!rawContextId.isBlank()) {
            try {
                conversationId = UUID.fromString(rawContextId);
            } catch (IllegalArgumentException ex) {
                return ResponseEntity.badRequest().body(rpcError(rpcId, -32602, "Invalid params: contextId must be UUID"));
            }
        }

        try {
            ChatResponse response = agentService.chat(conversationId, text, Channel.A2A);
            Map<String, Object> task = new LinkedHashMap<>();
            task.put("id", response.conversationId().toString());
            task.put("contextId", response.conversationId().toString());
            task.put("status", Map.of(
                    "state", "completed",
                    "message", Map.of(
                            "role", "agent",
                            "parts", List.of(Map.of("type", "text", "text", response.reply()))
                    )
            ));
            return ResponseEntity.ok(rpcResult(rpcId, task));
        } catch (NotFoundException ex) {
            return ResponseEntity.ok(rpcError(rpcId, -32004, "Task not found"));
        } catch (LlmException ex) {
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                    .body(rpcError(rpcId, -32000, "Agent LLM unavailable: " + ex.code().name()));
        }
    }

    private ResponseEntity<Map<String, Object>> handleGet(Object rpcId, JsonNode params) {
        String rawId = params.path("id").asString("");
        if (rawId.isBlank()) {
            return ResponseEntity.badRequest().body(rpcError(rpcId, -32602, "Invalid params: id is required"));
        }
        UUID id;
        try {
            id = UUID.fromString(rawId);
        } catch (IllegalArgumentException ex) {
            return ResponseEntity.badRequest().body(rpcError(rpcId, -32602, "Invalid params: id must be UUID"));
        }

        try {
            ConversationView view = agentService.getConversation(id);
            String lastText = view.messages().stream()
                    .filter(m -> "ASSISTANT".equals(m.role()))
                    .reduce((first, second) -> second)
                    .map(ConversationMessageView::content)
                    .orElse("");
            Map<String, Object> task = new LinkedHashMap<>();
            task.put("id", view.id().toString());
            task.put("contextId", view.id().toString());
            task.put("status", Map.of(
                    "state", "completed",
                    "message", Map.of(
                            "role", "agent",
                            "parts", List.of(Map.of("type", "text", "text", lastText))
                    )
            ));
            return ResponseEntity.ok(rpcResult(rpcId, task));
        } catch (NotFoundException ex) {
            return ResponseEntity.ok(rpcError(rpcId, -32004, "Task not found"));
        }
    }

    private String extractMessageText(JsonNode messageNode) {
        if (!messageNode.isObject()) {
            return null;
        }
        JsonNode parts = messageNode.path("parts");
        if (!parts.isArray()) {
            return null;
        }
        StringBuilder sb = new StringBuilder();
        for (JsonNode part : parts) {
            if ("text".equals(part.path("type").asString("")) || part.has("text")) {
                String t = part.path("text").asString("");
                if (!t.isBlank()) {
                    if (!sb.isEmpty()) {
                        sb.append('\n');
                    }
                    sb.append(t);
                }
            }
        }
        return sb.toString();
    }

    private boolean isAuthorized(String authHeader) {
        if (inboundToken.isEmpty()) {
            return true;
        }
        if (authHeader == null || !authHeader.startsWith("Bearer ")) {
            return false;
        }
        String provided = authHeader.substring("Bearer ".length()).trim();
        return MessageDigest.isEqual(
                provided.getBytes(StandardCharsets.UTF_8),
                inboundToken.getBytes(StandardCharsets.UTF_8)
        );
    }

    private Object extractRpcId(JsonNode idNode) {
        if (idNode == null || idNode.isNull() || idNode.isMissingNode()) {
            return null;
        }
        if (idNode.isNumber()) {
            return idNode.numberValue();
        }
        return idNode.asString();
    }

    private Map<String, Object> rpcResult(Object id, Object result) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("jsonrpc", "2.0");
        body.put("id", id);
        body.put("result", result);
        return body;
    }

    private Map<String, Object> rpcError(Object id, int code, String message) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("jsonrpc", "2.0");
        body.put("id", id);
        body.put("error", Map.of("code", code, "message", message));
        return body;
    }
}
