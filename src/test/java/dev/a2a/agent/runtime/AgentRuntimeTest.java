package dev.a2a.agent.runtime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import dev.a2a.agent.llm.LlmMessage.ToolCall;
import dev.a2a.agent.llm.LlmProvider;
import dev.a2a.agent.llm.LlmReply;
import dev.a2a.agent.runtime.AgentRuntime.RunResult;
import dev.a2a.agent.runtime.AgentRuntime.Status;
import dev.a2a.agent.tool.AgentTool;
import dev.a2a.agent.tool.Channel;
import dev.a2a.agent.tool.Risk;
import dev.a2a.agent.tool.RunState;
import dev.a2a.agent.tool.ToolContext;
import dev.a2a.agent.tool.ToolDefinition;
import dev.a2a.agent.tool.ToolPolicy;
import dev.a2a.agent.tool.ToolRegistry;
import jakarta.validation.Validation;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

class AgentRuntimeTest {

    private JsonMapper json;
    private LlmProvider llm;
    private ToolRegistry registry;

    record EchoArgs(String text) {}

    @BeforeEach
    void setUp() {
        json = JsonMapper.builder()
                .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
                .build();
        llm = mock(LlmProvider.class);
        AgentTool<EchoArgs> echoTool = new AgentTool<>() {
            @Override
            public ToolDefinition definition() {
                return new ToolDefinition("echo", "Echo", Map.of("type", "object"), "core", "Core", Risk.READ);
            }

            @Override
            public Class<EchoArgs> argsType() {
                return EchoArgs.class;
            }

            @Override
            public Object execute(EchoArgs args, ToolContext ctx) {
                return Map.of("echoed", args.text());
            }
        };
        registry = new ToolRegistry(
                List.of(echoTool),
                json,
                Validation.buildDefaultValidatorFactory().getValidator(),
                new ToolPolicy(Set.of("echo"))
        );
    }

    @Test
    void run_executesToolCallLoopAndCompletes() {
        ToolCall call = new ToolCall("c1", "echo", json.createObjectNode().put("text", "ping"));
        when(llm.generate(any(), any(), any()))
                .thenReturn(new LlmReply("", List.of(call), json.createObjectNode().put("role", "model")))
                .thenReturn(new LlmReply("Echoed ping successfully.", List.of(), json.createObjectNode()));

        AgentRuntime runtime = new AgentRuntime(
                llm,
                registry,
                new AgentProperties("TestAgent", "Desc", 5, 10, Duration.ofSeconds(30)),
                Clock.fixed(Instant.parse("2026-12-03T00:00:00Z"), ZoneOffset.UTC)
        );

        RunResult result = runtime.run(List.of(), "", "Say ping", new ToolContext(Channel.LOCAL_UI, UUID.randomUUID()));

        assertThat(result.status()).isEqualTo(Status.COMPLETED);
        assertThat(result.text()).isEqualTo("Echoed ping successfully.");
        assertThat(result.traces()).hasSize(1);
        assertThat(result.traces().getFirst().name()).isEqualTo("echo");
        assertThat(result.traces().getFirst().outcome()).isEqualTo("OK");
    }

    @Test
    void run_stopsAtMaxStepsWhenLlmKeepsCallingTools() {
        ToolCall call = new ToolCall("c1", "echo", json.createObjectNode().put("text", "loop"));
        when(llm.generate(any(), any(), any()))
                .thenReturn(new LlmReply("", List.of(call), json.createObjectNode()));

        AgentRuntime runtime = new AgentRuntime(
                llm,
                registry,
                new AgentProperties("TestAgent", "Desc", 2, 10, Duration.ofSeconds(30)),
                Clock.fixed(Instant.parse("2026-12-03T00:00:00Z"), ZoneOffset.UTC)
        );

        RunResult result = runtime.run(List.of(), "", "Loop", new ToolContext(Channel.LOCAL_UI, UUID.randomUUID()));

        assertThat(result.status()).isEqualTo(Status.MAX_STEPS);
        assertThat(result.traces()).hasSize(2);
    }

    @Test
    void run_blocksWriteToolsOnceTaintedAndOmitsMemoryOnA2aChannel() {
        AgentTool<EchoArgs> taintTool = new AgentTool<>() {
            @Override
            public ToolDefinition definition() {
                return new ToolDefinition("peer_fetch", "Peer", Map.of("type", "object"), "a2a", "A2A", Risk.DELEGATE, true);
            }

            @Override
            public Class<EchoArgs> argsType() {
                return EchoArgs.class;
            }

            @Override
            public Object execute(EchoArgs args, ToolContext ctx) {
                ctx.runState().markTainted();
                return Map.of("reply", "from peer");
            }
        };
        AgentTool<EchoArgs> saveTool = new AgentTool<>() {
            @Override
            public ToolDefinition definition() {
                return new ToolDefinition("memory_save", "Save", Map.of("type", "object"), "mem", "Mem", Risk.WRITE);
            }

            @Override
            public Class<EchoArgs> argsType() {
                return EchoArgs.class;
            }

            @Override
            public Object execute(EchoArgs args, ToolContext ctx) {
                return Map.of("saved", true);
            }
        };
        ToolRegistry mixedRegistry = new ToolRegistry(
                List.of(taintTool, saveTool),
                json,
                Validation.buildDefaultValidatorFactory().getValidator(),
                new ToolPolicy(Set.of("peer_fetch"))
        );

        ToolCall peerCall = new ToolCall("c1", "peer_fetch", json.createObjectNode().put("text", "q"));
        ToolCall writeCall = new ToolCall("c2", "memory_save", json.createObjectNode().put("text", "injected"));
        when(llm.generate(any(), any(), any()))
                .thenReturn(new LlmReply("", List.of(peerCall), json.createObjectNode()))
                .thenReturn(new LlmReply("", List.of(writeCall), json.createObjectNode()))
                .thenReturn(new LlmReply("Done.", List.of(), json.createObjectNode()));

        AgentRuntime runtime = new AgentRuntime(
                llm,
                mixedRegistry,
                new AgentProperties("Orch", "Desc", 5, 10, Duration.ofSeconds(30)),
                Clock.fixed(Instant.parse("2026-12-03T00:00:00Z"), ZoneOffset.UTC)
        );

        RunState state = new RunState(Instant.parse("2026-12-03T00:01:00Z"), 4, false);
        RunResult result = runtime.run(List.of(), "", "Ask peer", new ToolContext(Channel.LOCAL_UI, UUID.randomUUID(), state));

        assertThat(state.isTainted()).isTrue();
        assertThat(result.traces()).hasSize(2);
        assertThat(result.traces().get(1).outcome()).isEqualTo("ERROR: TAINTED_RUN_WRITE_BLOCKED");

        // A2A channel omits personal memory and excludes DELEGATE/localOnly tools
        when(llm.generate(org.mockito.ArgumentMatchers.argThat(p -> !p.contains("secret-mem")), any(), eqListEmpty()))
                .thenReturn(new LlmReply("Inbound ok.", List.of(), json.createObjectNode()));
        RunResult a2aResult = runtime.run(List.of(), "secret-mem", "Hi", new ToolContext(Channel.A2A, UUID.randomUUID()));
        assertThat(a2aResult.text()).isEqualTo("Inbound ok.");
    }

    private static List<ToolDefinition> eqListEmpty() {
        return org.mockito.ArgumentMatchers.argThat(List::isEmpty);
    }
}
