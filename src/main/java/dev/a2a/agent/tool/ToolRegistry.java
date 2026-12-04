package dev.a2a.agent.tool;

import dev.a2a.agent.llm.LlmMessage.ToolCall;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Central registry of all AgentTool plugins, responsible for discovery, policy filtering,
 * strict argument deserialization/validation, and safe invocation.
 */
@Component
public class ToolRegistry {

    private final Map<String, AgentTool<?>> tools = new TreeMap<>();
    private final JsonMapper json;
    private final Validator validator;
    private final ToolPolicy policy;

    public ToolRegistry(
            List<AgentTool<?>> beans,
            JsonMapper json,
            Validator validator,
            ToolPolicy policy
    ) {
        for (AgentTool<?> tool : beans) {
            String name = tool.definition().name();
            if (name == null || !name.matches("[a-zA-Z_][a-zA-Z0-9_]{0,63}")) {
                throw new IllegalStateException("Invalid tool name: " + name);
            }
            if (tools.putIfAbsent(name, tool) != null) {
                throw new IllegalStateException("Duplicate tool name: " + name);
            }
        }
        this.json = json;
        this.validator = validator;
        this.policy = policy;
    }

    public List<ToolDefinition> definitions(Channel channel) {
        return tools.values().stream()
                .map(AgentTool::definition)
                .filter(def -> policy.allows(def, channel))
                .toList();
    }

    public List<ToolDefinition> definitions(ToolContext ctx) {
        boolean tainted = ctx.runState() != null && ctx.runState().isTainted();
        return tools.values().stream()
                .map(AgentTool::definition)
                .filter(def -> policy.allows(def, ctx.channel()))
                .filter(def -> !tainted || (def.risk() != Risk.WRITE && def.risk() != Risk.DESTRUCTIVE))
                .toList();
    }

    public Map<String, Object> invoke(ToolCall call, ToolContext ctx) {
        if (call == null || call.name() == null) {
            return Map.of("error", "INVALID_TOOL_CALL");
        }
        AgentTool<?> tool = tools.get(call.name());
        if (tool == null || !policy.allows(tool.definition(), ctx.channel())) {
            return Map.of("error", "TOOL_NOT_AVAILABLE");
        }
        if (ctx.runState() != null
                && ctx.runState().isTainted()
                && (tool.definition().risk() == Risk.WRITE || tool.definition().risk() == Risk.DESTRUCTIVE)) {
            return Map.of("error", "TAINTED_RUN_WRITE_BLOCKED");
        }
        return dispatch(tool, call.args(), ctx);
    }

    private <A> Map<String, Object> dispatch(AgentTool<A> tool, JsonNode rawArgs, ToolContext ctx) {
        A args = parseAndValidate(tool, rawArgs);
        if (args == null) {
            return Map.of("error", "INVALID_ARGUMENTS");
        }
        try {
            Object result = tool.execute(args, ctx);
            return Map.of("result", result == null ? Map.of() : result);
        } catch (RuntimeException ex) {
            return Map.of("error", ex.getMessage() != null ? ex.getMessage() : "TOOL_EXECUTION_FAILED");
        }
    }

    private <A> A parseAndValidate(AgentTool<A> tool, JsonNode rawArgs) {
        try {
            JsonNode effective = rawArgs == null || rawArgs.isNull() ? json.createObjectNode() : rawArgs;
            A args = json.readerFor(tool.argsType())
                    .with(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
                    .readValue(effective);
            if (args == null) {
                return null;
            }
            Set<ConstraintViolation<A>> violations = validator.validate(args);
            return violations.isEmpty() ? args : null;
        } catch (JacksonException ex) {
            return null;
        }
    }
}
