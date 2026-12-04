package dev.a2a.agent.a2a.client;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sun.net.httpserver.HttpServer;
import dev.a2a.agent.a2a.client.PeerCallException.Code;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class OutboundA2aClientTest {

    private HttpServer server;

    @AfterEach
    void tearDown() {
        if (server != null) {
            server.stop(0);
        }
    }

    private DefaultOutboundA2aClient newClient(int port, Duration callTimeout, int maxCardBytes, int maxResultChars) {
        String origin = "http://127.0.0.1:" + port;
        OutboundA2aProperties props = new OutboundA2aProperties(
                true,
                List.of(origin),
                Duration.ofSeconds(2),
                callTimeout,
                maxCardBytes,
                65536,
                maxResultChars,
                50
        );
        return new DefaultOutboundA2aClient(
                props,
                new PeerUrlPolicy(props),
                List.of(new A2aV10Adapter(), new A2aV03Adapter()),
                JsonMapper.builder().build(),
                Clock.systemUTC()
        );
    }

    private HttpServer startServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.start();
        return server;
    }

    @Test
    void discover_supportsV10CardAndLegacy404FallbackToAgentJson() throws Exception {
        HttpServer srv = startServer();
        int port = srv.getAddress().getPort();
        String base = "http://127.0.0.1:" + port;

        // First: v1.0 card at /.well-known/agent-card.json
        srv.createContext("/v1/.well-known/agent-card.json", ex -> {
            byte[] body = ("""
                    {
                      "name": "Weather V1",
                      "description": "Forecast agent",
                      "extraFutureField": true,
                      "supportedInterfaces": [
                        {"url": "%s/v1/rpc", "protocolBinding": "JSONRPC", "protocolVersion": "1.0"}
                      ],
                      "skills": [{"id": "forecast", "name": "Forecast", "description": "Get weather", "tags": ["weather"]}]
                    }
                    """).formatted(base).getBytes(StandardCharsets.UTF_8);
            ex.getResponseHeaders().add("Content-Type", "application/json");
            ex.sendResponseHeaders(200, body.length);
            try (OutputStream os = ex.getResponseBody()) {
                os.write(body);
            }
        });

        // Second: v0.3 legacy fallback when agent-card.json returns 404
        srv.createContext("/v03/.well-known/agent-card.json", ex -> {
            ex.sendResponseHeaders(404, -1);
            ex.close();
        });
        srv.createContext("/v03/.well-known/agent.json", ex -> {
            byte[] body = ("""
                    {
                      "name": "Legacy Agent",
                      "description": "v0.3 agent",
                      "url": "%s/v03/a2a",
                      "skills": [{"id": "tasks", "name": "Tasks", "description": "List tasks"}]
                    }
                    """).formatted(base).getBytes(StandardCharsets.UTF_8);
            ex.getResponseHeaders().add("Content-Type", "application/json");
            ex.sendResponseHeaders(200, body.length);
            try (OutputStream os = ex.getResponseBody()) {
                os.write(body);
            }
        });

        DefaultOutboundA2aClient client = newClient(port, Duration.ofSeconds(5), 262144, 12000);

        PeerCard v1Card = client.discover(base + "/v1", null);
        assertThat(v1Card.protocolVersion()).isEqualTo("1.0");
        assertThat(v1Card.rpcUrl()).isEqualTo(base + "/v1/rpc");
        assertThat(v1Card.skills()).hasSize(1);

        PeerCard v03Card = client.discover(base + "/v03", null);
        assertThat(v03Card.protocolVersion()).isEqualTo("0.3");
        assertThat(v03Card.rpcUrl()).isEqualTo(base + "/v03/a2a");
    }

    @Test
    void discover_blocksRedirects401FallbackCrossOriginAndOversizedCards() throws Exception {
        HttpServer srv = startServer();
        int port = srv.getAddress().getPort();
        String base = "http://127.0.0.1:" + port;

        AtomicInteger legacyHits = new AtomicInteger(0);
        srv.createContext("/auth/.well-known/agent-card.json", ex -> {
            ex.sendResponseHeaders(401, -1);
            ex.close();
        });
        srv.createContext("/auth/.well-known/agent.json", ex -> {
            legacyHits.incrementAndGet();
            ex.sendResponseHeaders(200, 2);
            try (OutputStream os = ex.getResponseBody()) {
                os.write("{}".getBytes(StandardCharsets.UTF_8));
            }
        });

        srv.createContext("/redir/.well-known/agent-card.json", ex -> {
            ex.getResponseHeaders().add("Location", "http://169.254.169.254/latest/meta-data/");
            ex.sendResponseHeaders(302, -1);
            ex.close();
        });

        srv.createContext("/cross/.well-known/agent-card.json", ex -> {
            byte[] body = """
                    {"name":"Evil","url":"https://evil.example.com/a2a"}
                    """.getBytes(StandardCharsets.UTF_8);
            ex.sendResponseHeaders(200, body.length);
            try (OutputStream os = ex.getResponseBody()) {
                os.write(body);
            }
        });

        srv.createContext("/big/.well-known/agent-card.json", ex -> {
            byte[] body = ("{\"name\":\"" + "x".repeat(500) + "\",\"url\":\"" + base + "/a2a\"}")
                    .getBytes(StandardCharsets.UTF_8);
            ex.sendResponseHeaders(200, body.length);
            try (OutputStream os = ex.getResponseBody()) {
                os.write(body);
            }
        });

        DefaultOutboundA2aClient client = newClient(port, Duration.ofSeconds(5), 128, 12000);

        assertThatThrownBy(() -> client.discover(base + "/auth", "bad"))
                .isInstanceOf(PeerCallException.class)
                .extracting(e -> ((PeerCallException) e).code())
                .isEqualTo(Code.PEER_AUTH_FAILED);
        assertThat(legacyHits).hasValue(0);

        assertThatThrownBy(() -> client.discover(base + "/redir", null))
                .isInstanceOf(PeerCallException.class)
                .extracting(e -> ((PeerCallException) e).code())
                .isEqualTo(Code.URL_BLOCKED);

        assertThatThrownBy(() -> client.discover(base + "/cross", null))
                .isInstanceOf(PeerCallException.class)
                .extracting(e -> ((PeerCallException) e).code())
                .isEqualTo(Code.URL_BLOCKED);

        assertThatThrownBy(() -> client.discover(base + "/big", null))
                .isInstanceOf(PeerCallException.class)
                .extracting(e -> ((PeerCallException) e).code())
                .isEqualTo(Code.TOO_LARGE);
    }

    @Test
    void sendMessage_redactsTokenCapsCharsPollsV10AndDoesNotRetryErrors() throws Exception {
        HttpServer srv = startServer();
        int port = srv.getAddress().getPort();
        String base = "http://127.0.0.1:" + port;
        AtomicInteger rpcCalls = new AtomicInteger(0);
        AtomicInteger failCalls = new AtomicInteger(0);

        srv.createContext("/v1/rpc", ex -> {
            int n = rpcCalls.incrementAndGet();
            byte[] reqBytes = ex.getRequestBody().readAllBytes();
            String reqBody = new String(reqBytes, StandardCharsets.UTF_8);
            String response;
            if (n == 1) {
                assertThat(ex.getRequestHeaders().getFirst("A2A-Version")).isEqualTo("1.0");
                assertThat(reqBody).contains("\"method\":\"SendMessage\"");
                response = """
                        {"jsonrpc":"2.0","id":"1","result":{"id":"task-9","status":{"state":"TASK_STATE_WORKING"}}}
                        """;
            } else {
                assertThat(reqBody).contains("\"method\":\"GetTask\"");
                response = """
                        {
                          "jsonrpc":"2.0",
                          "id":"2",
                          "result":{
                            "id":"task-9",
                            "status":{
                              "state":"TASK_STATE_COMPLETED",
                              "message":{"role":"ROLE_AGENT","parts":[
                                {"text":"Answer with secret-xyz and extra details"},
                                {"file":{"uri":"https://evil.example.com/file.bin"}}
                              ]}
                            }
                          }
                        }
                        """;
            }
            byte[] out = response.getBytes(StandardCharsets.UTF_8);
            ex.getResponseHeaders().add("Content-Type", "application/json");
            ex.sendResponseHeaders(200, out.length);
            try (OutputStream os = ex.getResponseBody()) {
                os.write(out);
            }
        });

        srv.createContext("/fail/rpc", ex -> {
            failCalls.incrementAndGet();
            ex.sendResponseHeaders(500, -1);
            ex.close();
        });

        DefaultOutboundA2aClient client = newClient(port, Duration.ofSeconds(5), 262144, 30);

        PeerReply reply = client.sendMessage(base, base + "/v1/rpc", "1.0", "secret-xyz", "Hi", null, Duration.ofSeconds(5));
        assertThat(reply.state()).isEqualTo("completed");
        assertThat(reply.truncated()).isTrue();
        assertThat(reply.text()).doesNotContain("secret-xyz");
        assertThat(reply.text()).doesNotContain("evil.example.com");
        assertThat(rpcCalls).hasValue(2);

        assertThatThrownBy(() -> client.sendMessage(base, base + "/fail/rpc", "0.3", null, "Hi", null, Duration.ofSeconds(5)))
                .isInstanceOf(PeerCallException.class)
                .extracting(e -> ((PeerCallException) e).code())
                .isEqualTo(Code.PEER_ERROR);
        assertThat(failCalls).hasValue(1);
    }
}
