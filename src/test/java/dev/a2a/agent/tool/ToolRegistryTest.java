package dev.a2a.agent.tool;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.a2a.agent.llm.LlmMessage.ToolCall;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import jakarta.validation.constraints.NotBlank;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

class ToolRegistryTest {

    private JsonMapper json;
    private Validator validator;

    record SampleArgs(@NotBlank String query) {}

    @BeforeEach
    void setUp() {
        json = JsonMapper.builder()
                .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
                .build();
        validator = Validation.buildDefaultValidatorFactory().getValidator();
    }

    @Test
    void registry_filtersA2aChannelAndBlocksWriteTools() {
        AtomicBoolean writeCalled = new AtomicBoolean(false);
        AgentTool<SampleArgs> readTool = stubTool("read_tool", Risk.READ, args -> Map.of("q", args.query()));
        AgentTool<SampleArgs> writeTool = stubTool("write_tool", Risk.WRITE, args -> {
            writeCalled.set(true);
            return Map.of("ok", true);
        });

        ToolPolicy policy = new ToolPolicy(Set.of("read_tool", "write_tool"));
        ToolRegistry registry = new ToolRegistry(List.of(readTool, writeTool), json, validator, policy);

        assertThat(registry.definitions(Channel.LOCAL_UI)).hasSize(2);
        assertThat(registry.definitions(Channel.A2A))
                .extracting(ToolDefinition::name)
                .containsExactly("read_tool");

        ObjectNode args = json.createObjectNode().put("query", "hello");
        Map<String, Object> a2aWriteResult = registry.invoke(
                new ToolCall("1", "write_tool", args),
                new ToolContext(Channel.A2A, UUID.randomUUID())
        );
        assertThat(a2aWriteResult).containsEntry("error", "TOOL_NOT_AVAILABLE");
        assertThat(writeCalled).isFalse();
    }

    @Test
    void invoke_rejectsUnknownPropertiesAndInvalidValidationWithoutExecutingTool() {
        AtomicBoolean executed = new AtomicBoolean(false);
        AgentTool<SampleArgs> readTool = stubTool("read_tool", Risk.READ, args -> {
            executed.set(true);
            return Map.of("ok", true);
        });
        ToolRegistry registry = new ToolRegistry(List.of(readTool), json, validator, new ToolPolicy(Set.of("read_tool")));
        ToolContext ctx = new ToolContext(Channel.LOCAL_UI, UUID.randomUUID());

        ObjectNode extraField = json.createObjectNode().put("query", "hi").put("unexpected", "bad");
        assertThat(registry.invoke(new ToolCall("1", "read_tool", extraField), ctx))
                .containsEntry("error", "INVALID_ARGUMENTS");

        ObjectNode blankQuery = json.createObjectNode().put("query", "   ");
        assertThat(registry.invoke(new ToolCall("2", "read_tool", blankQuery), ctx))
                .containsEntry("error", "INVALID_ARGUMENTS");

        assertThat(registry.invoke(new ToolCall("3", "missing_tool", json.createObjectNode()), ctx))
                .containsEntry("error", "TOOL_NOT_AVAILABLE");

        assertThat(executed).isFalse();
    }

    @Test
    void constructor_rejectsDuplicateOrInvalidToolNames() {
        AgentTool<SampleArgs> t1 = stubTool("dup_tool", Risk.READ, a -> Map.of());
        AgentTool<SampleArgs> t2 = stubTool("dup_tool", Risk.READ, a -> Map.of());
        assertThatThrownBy(() -> new ToolRegistry(List.of(t1, t2), json, validator, new ToolPolicy(Set.of())))
                .isInstanceOf(IllegalStateException.class);

        AgentTool<SampleArgs> invalid = stubTool("bad-name!", Risk.READ, a -> Map.of());
        assertThatThrownBy(() -> new ToolRegistry(List.of(invalid), json, validator, new ToolPolicy(Set.of())))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void registry_blocksLocalOnlyAndDelegateToolsOnA2aAndBlocksWritesWhenTainted() {
        AtomicBoolean delegateCalled = new AtomicBoolean(false);
        AtomicBoolean writeCalled = new AtomicBoolean(false);

        AgentTool<SampleArgs> localRead = stubTool("local_read", Risk.READ, true, a -> Map.of("ok", true));
        AgentTool<SampleArgs> delegateTool = stubTool("delegate_tool", Risk.DELEGATE, true, a -> {
            delegateCalled.set(true);
            return Map.of("ok", true);
        });
        AgentTool<SampleArgs> writeTool = stubTool("write_tool", Risk.WRITE, false, a -> {
            writeCalled.set(true);
            return Map.of("ok", true);
        });

        // Misconfigured allowedTools attempts to allow local_read and delegate_tool on A2A; ToolPolicy must block both.
        ToolPolicy policy = new ToolPolicy(Set.of("local_read", "delegate_tool"));
        ToolRegistry registry = new ToolRegistry(List.of(localRead, delegateTool, writeTool), json, validator, policy);

        assertThat(registry.definitions(Channel.A2A)).isEmpty();
        assertThat(registry.definitions(Channel.LOCAL_UI)).hasSize(3);

        ObjectNode args = json.createObjectNode().put("query", "hello");
        assertThat(registry.invoke(new ToolCall("1", "delegate_tool", args), new ToolContext(Channel.A2A, UUID.randomUUID())))
                .containsEntry("error", "TOOL_NOT_AVAILABLE");
        assertThat(registry.invoke(new ToolCall("2", "local_read", args), new ToolContext(Channel.A2A, UUID.randomUUID())))
                .containsEntry("error", "TOOL_NOT_AVAILABLE");
        assertThat(delegateCalled).isFalse();

        // Tainted RunState blocks WRITE tools even on LOCAL_UI
        RunState taintedState = new RunState(null, 4, true);
        ToolContext taintedCtx = new ToolContext(Channel.LOCAL_UI, UUID.randomUUID(), taintedState);
        assertThat(registry.definitions(taintedCtx))
                .extracting(ToolDefinition::name)
                .containsExactlyInAnyOrder("local_read", "delegate_tool");
        assertThat(registry.invoke(new ToolCall("3", "write_tool", args), taintedCtx))
                .containsEntry("error", "TAINTED_RUN_WRITE_BLOCKED");
        assertThat(writeCalled).isFalse();
    }

    private AgentTool<SampleArgs> stubTool(String name, Risk risk, java.util.function.Function<SampleArgs, Object> fn) {
        return stubTool(name, risk, false, fn);
    }

    private AgentTool<SampleArgs> stubTool(
            String name,
            Risk risk,
            boolean localOnly,
            java.util.function.Function<SampleArgs, Object> fn
    ) {
        return new AgentTool<>() {
            @Override
            public ToolDefinition definition() {
                return new ToolDefinition(name, "desc", Map.of("type", "object"), "skill", "Skill", risk, localOnly);
            }

            @Override
            public Class<SampleArgs> argsType() {
                return SampleArgs.class;
            }

            @Override
            public Object execute(SampleArgs args, ToolContext ctx) {
                return fn.apply(args);
            }
        };
    }
}
