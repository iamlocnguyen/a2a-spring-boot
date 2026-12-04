package dev.a2a.agent.llm.gemini;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import dev.a2a.agent.llm.LlmException;
import dev.a2a.agent.llm.LlmException.Code;
import dev.a2a.agent.llm.LlmMessage;
import dev.a2a.agent.llm.LlmMessage.ToolCall;
import dev.a2a.agent.llm.LlmMessage.ToolResult;
import dev.a2a.agent.llm.LlmReply;
import dev.a2a.agent.tool.Risk;
import dev.a2a.agent.tool.ToolDefinition;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class GeminiLlmProviderTest {

    private JsonMapper json;
    private MockRestServiceServer server;
    private GeminiLlmProvider provider;

    @BeforeEach
    void setUp() {
        json = JsonMapper.builder()
                .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
                .build();
        RestClient.Builder builder = RestClient.builder()
                .baseUrl("https://generativelanguage.googleapis.com");
        server = MockRestServiceServer.bindTo(builder).build();
        GeminiProperties props = new GeminiProperties(
                "secret-gemini-key",
                "gemini-2.5-flash",
                "https://generativelanguage.googleapis.com"
        );
        provider = new GeminiLlmProvider(builder.build(), props, json);
    }

    @Test
    void generate_parsesTextAndIgnoresUnknownProviderFields() {
        String body = """
                {
                  "candidates": [{
                    "content": {
                      "role": "model",
                      "parts": [{"text": "Hello from Gemini!"}]
                    },
                    "finishReason": "STOP",
                    "avgLogprobs": -0.123
                  }],
                  "usageMetadata": {"totalTokenCount": 42},
                  "modelVersion": "gemini-2.5-flash"
                }
                """;
        server.expect(requestTo("https://generativelanguage.googleapis.com/v1beta/models/gemini-2.5-flash:generateContent"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(header("x-goog-api-key", "secret-gemini-key"))
                .andRespond(withSuccess(body, MediaType.APPLICATION_JSON));

        LlmReply reply = provider.generate("System", List.of(new LlmMessage.User("Hi")), List.of());

        assertThat(reply.text()).isEqualTo("Hello from Gemini!");
        assertThat(reply.calls()).isEmpty();
        server.verify();
    }

    @Test
    void generate_parsesFunctionCallAndPreservesOpaqueThoughtSignature() {
        String firstResponse = """
                {
                  "candidates": [{
                    "content": {
                      "role": "model",
                      "parts": [{
                        "functionCall": {"id": "call-1", "name": "task_list", "args": {"status": "TODO"}},
                        "thoughtSignature": "sig-abc-123"
                      }]
                    },
                    "finishReason": "STOP"
                  }]
                }
                """;
        String secondResponse = """
                {
                  "candidates": [{
                    "content": {"role": "model", "parts": [{"text": "You have 0 TODO tasks."}]},
                    "finishReason": "STOP"
                  }]
                }
                """;
        server.expect(requestTo("https://generativelanguage.googleapis.com/v1beta/models/gemini-2.5-flash:generateContent"))
                .andRespond(withSuccess(firstResponse, MediaType.APPLICATION_JSON));
        server.expect(requestTo("https://generativelanguage.googleapis.com/v1beta/models/gemini-2.5-flash:generateContent"))
                .andExpect(req -> {
                    JsonNode sent = json.readTree(req.getBody().toString());
                    assertThat(sent.path("contents").path(1).path("parts").path(0).path("thoughtSignature").asString())
                            .isEqualTo("sig-abc-123");
                })
                .andRespond(withSuccess(secondResponse, MediaType.APPLICATION_JSON));

        ToolDefinition toolDef = new ToolDefinition(
                "task_list", "List tasks", Map.of("type", "object"), "tasks", "Tasks", Risk.READ
        );
        LlmReply firstReply = provider.generate("System", List.of(new LlmMessage.User("List TODO")), List.of(toolDef));

        assertThat(firstReply.calls()).hasSize(1);
        ToolCall call = firstReply.calls().getFirst();
        assertThat(call.name()).isEqualTo("task_list");
        assertThat(firstReply.opaque().path("parts").path(0).path("thoughtSignature").asString())
                .isEqualTo("sig-abc-123");

        LlmReply secondReply = provider.generate(
                "System",
                List.of(
                        new LlmMessage.User("List TODO"),
                        new LlmMessage.ModelCalls(firstReply.opaque()),
                        new LlmMessage.ToolResults(List.of(new ToolResult(call, Map.of("items", List.of()))))
                ),
                List.of(toolDef)
        );
        assertThat(secondReply.text()).isEqualTo("You have 0 TODO tasks.");
        server.verify();
    }

    @Test
    void generate_throwsNotConfiguredWhenApiKeyBlank() {
        GeminiLlmProvider unconfigured = new GeminiLlmProvider(
                RestClient.create(),
                new GeminiProperties("", "gemini-2.5-flash", "https://generativelanguage.googleapis.com"),
                json
        );
        assertThatThrownBy(() -> unconfigured.generate("Sys", List.of(new LlmMessage.User("Hi")), List.of()))
                .isInstanceOf(LlmException.class)
                .extracting(e -> ((LlmException) e).code())
                .isEqualTo(Code.NOT_CONFIGURED);
    }

    @Test
    void generate_mapsAuthAndRateLimitWithoutLeakingSecret() {
        server.expect(requestTo("https://generativelanguage.googleapis.com/v1beta/models/gemini-2.5-flash:generateContent"))
                .andRespond(withStatus(HttpStatus.UNAUTHORIZED).body("invalid secret-gemini-key"));

        assertThatThrownBy(() -> provider.generate("Sys", List.of(new LlmMessage.User("Hi")), List.of()))
                .isInstanceOf(LlmException.class)
                .satisfies(ex -> {
                    LlmException llmEx = (LlmException) ex;
                    assertThat(llmEx.code()).isEqualTo(Code.AUTH);
                    assertThat(llmEx.getMessage()).doesNotContain("secret-gemini-key");
                });

        server.reset();
        server.expect(requestTo("https://generativelanguage.googleapis.com/v1beta/models/gemini-2.5-flash:generateContent"))
                .andRespond(withStatus(HttpStatus.TOO_MANY_REQUESTS));

        assertThatThrownBy(() -> provider.generate("Sys", List.of(new LlmMessage.User("Hi")), List.of()))
                .isInstanceOf(LlmException.class)
                .extracting(e -> ((LlmException) e).code())
                .isEqualTo(Code.RATE_LIMITED);
    }

    @Test
    void generate_rejectsBlockedOrMalformedResponses() {
        String blocked = """
                {"promptFeedback": {"blockReason": "SAFETY"}}
                """;
        server.expect(requestTo("https://generativelanguage.googleapis.com/v1beta/models/gemini-2.5-flash:generateContent"))
                .andRespond(withSuccess(blocked, MediaType.APPLICATION_JSON));

        assertThatThrownBy(() -> provider.generate("Sys", List.of(new LlmMessage.User("Hi")), List.of()))
                .isInstanceOf(LlmException.class)
                .extracting(e -> ((LlmException) e).code())
                .isEqualTo(Code.BLOCKED);

        server.reset();
        server.expect(requestTo("https://generativelanguage.googleapis.com/v1beta/models/gemini-2.5-flash:generateContent"))
                .andRespond(withSuccess("{not-json", MediaType.APPLICATION_JSON));

        assertThatThrownBy(() -> provider.generate("Sys", List.of(new LlmMessage.User("Hi")), List.of()))
                .isInstanceOf(LlmException.class)
                .extracting(e -> ((LlmException) e).code())
                .isEqualTo(Code.BAD_RESPONSE);
    }
}
