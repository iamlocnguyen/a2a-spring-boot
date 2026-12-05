package dev.a2a.agent.llm.vertex;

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
import dev.a2a.agent.llm.LlmReply;
import java.time.Clock;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.json.JsonMapper;

class VertexGeminiLlmProviderTest {

    private final JsonMapper json = JsonMapper.builder().build();

    @Test
    void baseUri_routesGlobalMultiRegionAndRegionalHosts() {
        assertThat(new VertexGeminiProperties("proj-1", "global", "ep-1", "tok", "").baseUri().toString())
                .isEqualTo("https://aiplatform.googleapis.com");
        assertThat(new VertexGeminiProperties("proj-1", "us", "ep-1", "tok", "").baseUri().toString())
                .isEqualTo("https://aiplatform.us.rep.googleapis.com");
        assertThat(new VertexGeminiProperties("proj-1", "eu", "ep-1", "tok", "").baseUri().toString())
                .isEqualTo("https://aiplatform.eu.rep.googleapis.com");
        assertThat(new VertexGeminiProperties("proj-1", "us-central1", "ep-1", "tok", "").baseUri().toString())
                .isEqualTo("https://us-central1-aiplatform.googleapis.com");
    }

    @Test
    void validateForActiveProvider_failsFastWhenCoordinatesOrCredentialsMissing() {
        VertexGeminiProperties missingCreds = new VertexGeminiProperties("proj-1", "us-central1", "ep-1", "", "");
        assertThatThrownBy(missingCreds::validateForActiveProvider)
                .isInstanceOf(IllegalStateException.class);

        VertexGeminiProperties badLocation = new VertexGeminiProperties("proj-1", "us/evil", "ep-1", "tok", "");
        assertThatThrownBy(badLocation::validateForActiveProvider)
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void generate_callsVertexEndpointWithBearerTokenAndMapsErrors() {
        VertexGeminiProperties props = new VertexGeminiProperties(
                "my-project", "us-central1", "1234567890", "oauth-token-xyz", ""
        );
        RestClient.Builder builder = RestClient.builder().baseUrl(props.baseUri().toString());
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        VertexTokenProvider tokenProvider = new VertexTokenProvider(props, RestClient.create(), json, Clock.systemUTC());
        VertexGeminiLlmProvider provider = new VertexGeminiLlmProvider(builder.build(), props, tokenProvider, json);

        server.expect(requestTo("https://us-central1-aiplatform.googleapis.com/v1/projects/my-project/locations/us-central1/endpoints/1234567890:generateContent"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(header("Authorization", "Bearer oauth-token-xyz"))
                .andRespond(withSuccess("""
                        {"candidates":[{"content":{"role":"model","parts":[{"text":"Tuned reply"}]},"finishReason":"STOP"}]}
                        """, MediaType.APPLICATION_JSON));

        LlmReply reply = provider.generate("Sys", List.of(new LlmMessage.User("Hi")), List.of());
        assertThat(reply.text()).isEqualTo("Tuned reply");
        server.verify();

        server.reset();
        server.expect(requestTo("https://us-central1-aiplatform.googleapis.com/v1/projects/my-project/locations/us-central1/endpoints/1234567890:generateContent"))
                .andRespond(withStatus(HttpStatus.UNAUTHORIZED));
        assertThatThrownBy(() -> provider.generate("Sys", List.of(new LlmMessage.User("Hi")), List.of()))
                .isInstanceOf(LlmException.class)
                .extracting(e -> ((LlmException) e).code())
                .isEqualTo(Code.AUTH);
    }
}
