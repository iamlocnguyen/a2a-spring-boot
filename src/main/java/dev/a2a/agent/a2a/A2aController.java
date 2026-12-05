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
import java.util.Locale;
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
 * Exposes the A2A discovery Agent Card and JSON-RPC 2.0 inbound gateway supporting both
 * A2A v0.3 (message/send, tasks/send, tasks/get) and A2A v1.0 (SendMessage, GetTask).
 */
@RestController
public class A2aController {

    private enum Dialect {
        V03,
        V10
    }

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
        if (idNode != null && !(idNode.isTextual() || idNode.isNumber() || idNode.isNull())) {
            return ResponseEntity.badRequest().body(rpcError(null, -32600, "Invalid Request"));
        }
        Object rpcId = extractRpcId(idNode);
        String jsonrpc = root.path("jsonrpc").asString("");
        String method = root.path("method").asString("");
        JsonNode params = root.path("params");

        if (!"2.0".equals(jsonrpc) || method.isBlank() || !params.isObject()) {
            return ResponseEntity.badRequest().body(rpcError(rpcId, -32600, "Invalid Request"));
        }

        return switch (method) {
            case "message/send", "tasks/send" -> handleSend(rpcId, params, Dialect.V03);
            case "SendMessage" -> handleSend(rpcId, params, Dialect.V10);
            case "tasks/get" -> handleGet(rpcId, params, Dialect.V03);
            case "GetTask" -> handleGet(rpcId, params, Dialect.V10);
            default -> ResponseEntity.ok(rpcError(rpcId, -32601, "Method not found: " + method));
        };
    }

    private ResponseEntity<Map<String, Object>> handleSend(Object rpcId, JsonNode params, Dialect dialect) {
        JsonNode msgNode = params.path("message");
        if (!msgNode.isObject()) {
            return ResponseEntity.badRequest().body(rpcError(rpcId, -32602, "Invalid params: message object is required"));
        }
        if (msgNode.hasNonNull("role")) {
            String role = msgNode.path("role").asString("").trim().toLowerCase(Locale.ROOT);
            if (!"user".equals(role) && !"role_user".equals(role)) {
                return ResponseEntity.badRequest().body(rpcError(rpcId, -32602, "Invalid params: unsupported role"));
            }
        }

        String text = extractMessageText(msgNode);
        if (text == null || text.isBlank()) {
            return ResponseEntity.badRequest().body(rpcError(rpcId, -32602, "Invalid params: message text is required"));
        }

        String msgCtx = msgNode.path("contextId").asString("").trim();
        String paramCtx = params.path("contextId").asString("").trim();
        if (!msgCtx.isEmpty() && !paramCtx.isEmpty() && !msgCtx.equals(paramCtx)) {
            return ResponseEntity.badRequest().body(rpcError(rpcId, -32602, "Invalid params: conflicting contextId"));
        }
        String rawContextId = !msgCtx.isEmpty() ? msgCtx : paramCtx;

        UUID conversationId = null;
        if (!rawContextId.isEmpty()) {
            try {
                conversationId = UUID.fromString(rawContextId);
            } catch (IllegalArgumentException ex) {
                return ResponseEntity.badRequest().body(rpcError(rpcId, -32602, "Invalid params: contextId must be UUID"));
            }
        }

        try {
            ChatResponse response = agentService.chat(conversationId, text, Channel.A2A);
            Map<String, Object> result = formatTaskResult(
                    response.conversationId().toString(),
                    response.reply(),
                    dialect
            );
            return ResponseEntity.ok(rpcResult(rpcId, result));
        } catch (NotFoundException ex) {
            return ResponseEntity.ok(rpcError(rpcId, -32004, "Task not found"));
        } catch (LlmException ex) {
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                    .body(rpcError(rpcId, -32000, "Agent LLM unavailable: " + ex.code().name()));
        }
    }

    private ResponseEntity<Map<String, Object>> handleGet(Object rpcId, JsonNode params, Dialect dialect) {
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
            ConversationView view = agentService.getConversation(id, Channel.A2A);
            String lastText = view.messages().stream()
                    .filter(m -> "ASSISTANT".equals(m.role()))
                    .reduce((first, second) -> second)
                    .map(ConversationMessageView::content)
                    .orElse("");
            Map<String, Object> result = formatTaskResult(view.id().toString(), lastText, dialect);
            return ResponseEntity.ok(rpcResult(rpcId, result));
        } catch (NotFoundException ex) {
            return ResponseEntity.ok(rpcError(rpcId, -32004, "Task not found"));
        }
    }

    private Map<String, Object> formatTaskResult(String id, String replyText, Dialect dialect) {
        Map<String, Object> task = new LinkedHashMap<>();
        task.put("id", id);
        task.put("contextId", id);
        if (dialect == Dialect.V10) {
            task.put("status", Map.of(
                    "state", "TASK_STATE_COMPLETED",
                    "message", Map.of(
                            "role", "ROLE_AGENT",
                            "parts", List.of(Map.of("text", replyText))
                    )
            ));
            return Map.of("task", task);
        }
        task.put("status", Map.of(
                "state", "completed",
                "message", Map.of(
                        "role", "agent",
                        "parts", List.of(Map.of("type", "text", "text", replyText))
                )
        ));
        return task;
    }

    private boolean isAuthorized(String authHeader) {
        if (inboundToken.isEmpty()) {
            return true;
        }
        if (authHeader == null || !authHeader.startsWith("Bearer ")) {
            return false;
        }
        String supplied = authHeader.substring("Bearer ".length()).trim();
        return MessageDigest.isEqual(
                inboundToken.getBytes(StandardCharsets.UTF_8),
                supplied.getBytes(StandardCharsets.UTF_8)
        );
    }

    private String extractMessageText(JsonNode messageNode) {
        if (!messageNode.isObject()) {
            return null;
        }
        JsonNode parts = messageNode.path("parts");
        if (!parts.isArray() || parts.isEmpty()) {
            return null;
        }
        StringBuilder combined = new StringBuilder();
        for (JsonNode part : parts) {
            if (!part.isObject()) {
                continue;
            }
            String type = part.path("type").asString("");
            String kind = part.path("kind").asString("");
            boolean isText = "text".equalsIgnoreCase(type)
                    || "text".equalsIgnoreCase(kind)
                    || (type.isEmpty() && kind.isEmpty() && part.has("text"));
            if (isText && part.path("text").isString()) {
                String value = part.path("text").asString("");
                if (!value.isBlank()) {
                    if (!combined.isEmpty()) {
                        combined.append('\n');
                    }
                    combined.append(value);
                }
            }
        }
        return combined.isEmpty() ? null : combined.toString();
    }

    private Object extractRpcId(JsonNode idNode) {
        if (idNode == null || idNode.isNull()) {
            return null;
        }
        if (idNode.isNumber()) {
            return idNode.numberValue();
        }
        if (idNode.isTextual()) {
            return idNode.asString();
        }
        return null;
    }

    private Map<String, Object> rpcResult(Object id, Object result) {
        Map<String, Object> resp = new LinkedHashMap<>();
        resp.put("jsonrpc", "2.0");
        resp.put("id", id);
        resp.put("result", result);
        return resp;
    }

    private Map<String, Object> rpcError(Object id, int code, String message) {
        Map<String, Object> resp = new LinkedHashMap<>();
        resp.put("jsonrpc", "2.0");
        resp.put("id", id);
        resp.put("error", Map.of("code", code, "message", message));
        return resp;
    }
}
