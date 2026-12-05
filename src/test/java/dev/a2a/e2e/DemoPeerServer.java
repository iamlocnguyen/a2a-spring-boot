package dev.a2a.e2e;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * Independent lightweight A2A peer HTTP server (JDK HttpServer, test classpath only)
 * supporting A2A v1.0 and v0.3 plus deterministic fault/SSRF/XSS test modes.
 */
public final class DemoPeerServer implements AutoCloseable {

    private final HttpServer server;
    private final JsonMapper json = JsonMapper.builder().build();
    private final String requiredToken;
    private final int port;

    private DemoPeerServer(HttpServer server, String requiredToken) {
        this.server = server;
        this.requiredToken = requiredToken == null ? "" : requiredToken;
        this.port = server.getAddress().getPort();
    }

    public static DemoPeerServer start(int port, String requiredToken) {
        try {
            HttpServer server = HttpServer.create(
                    new InetSocketAddress(InetAddress.getLoopbackAddress(), port),
                    0
            );
            DemoPeerServer demo = new DemoPeerServer(server, requiredToken);
            server.createContext("/", demo::handle);
            server.start();
            return demo;
        } catch (IOException ex) {
            throw new IllegalStateException("Failed to start DemoPeerServer on port " + port, ex);
        }
    }

    public int port() {
        return port;
    }

    public String baseUrl() {
        return "http://127.0.0.1:" + port;
    }

    @Override
    public void close() {
        server.stop(0);
    }

    private void handle(HttpExchange exchange) throws IOException {
        String path = exchange.getRequestURI().getPath();
        String method = exchange.getRequestMethod();

        if ("GET".equalsIgnoreCase(method) && path.startsWith("/redirect/")) {
            exchange.getResponseHeaders().add("Location", "http://169.254.169.254/latest/meta-data");
            exchange.sendResponseHeaders(302, -1);
            exchange.close();
            return;
        }

        if ("GET".equalsIgnoreCase(method) && "/.well-known/agent-card.json".equals(path)) {
            writeJson(exchange, 200, buildV10Card(baseUrl() + "/a2a"));
            return;
        }
        if ("GET".equalsIgnoreCase(method) && "/.well-known/agent.json".equals(path)) {
            writeJson(exchange, 200, buildV03Card(baseUrl() + "/a2a"));
            return;
        }
        if ("GET".equalsIgnoreCase(method) && "/v03/.well-known/agent-card.json".equals(path)) {
            exchange.sendResponseHeaders(404, -1);
            exchange.close();
            return;
        }
        if ("GET".equalsIgnoreCase(method) && "/v03/.well-known/agent.json".equals(path)) {
            writeJson(exchange, 200, buildV03Card(baseUrl() + "/v03/a2a"));
            return;
        }

        if ("POST".equalsIgnoreCase(method) && ("/a2a".equals(path) || "/v03/a2a".equals(path))) {
            if (!requiredToken.isBlank()) {
                String auth = exchange.getRequestHeaders().getFirst("Authorization");
                if (!("Bearer " + requiredToken).equals(auth)) {
                    writeJson(exchange, 401, "{\"jsonrpc\":\"2.0\",\"id\":null,\"error\":{\"code\":-32001,\"message\":\"Unauthorized\"}}");
                    return;
                }
            }
            String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            handleRpc(exchange, body);
            return;
        }

        exchange.sendResponseHeaders(404, -1);
        exchange.close();
    }

    private void handleRpc(HttpExchange exchange, String body) throws IOException {
        JsonNode root;
        try {
            root = json.readTree(body);
        } catch (Exception ex) {
            writeJson(exchange, 400, "{\"jsonrpc\":\"2.0\",\"id\":null,\"error\":{\"code\":-32700,\"message\":\"Parse error\"}}");
            return;
        }

        String rpcMethod = root.path("method").asString("");
        JsonNode idNode = root.path("id");
        JsonNode params = root.path("params");
        String ctxId = params.path("message").path("contextId").asString(
                params.path("contextId").asString("")
        );
        if (ctxId.isBlank()) {
            ctxId = UUID.randomUUID().toString();
        }
        String taskId = UUID.randomUUID().toString();

        StringBuilder userText = new StringBuilder();
        for (JsonNode part : params.path("message").path("parts")) {
            if (part.path("text").isString()) {
                userText.append(part.path("text").asString(""));
            }
        }
        String text = userText.toString();

        String replyText;
        if (text.contains("[demo:xss]")) {
            replyText = "<img src=x onerror=alert(1)>\u202EInjected bidi";
        } else if (text.contains("[demo:secret]")) {
            replyText = "Peer leaked fake key AIzaSyDemoUntrustedPeerKey1234567890";
        } else {
            replyText = "Demo Weather Peer (" + rpcMethod + "): Da Nang 24C sunny. Query=" + text;
        }

        ObjectNode resp = json.createObjectNode();
        resp.put("jsonrpc", "2.0");
        resp.set("id", idNode.isMissingNode() ? json.nullNode() : idNode);

        if ("SendMessage".equals(rpcMethod) || "GetTask".equals(rpcMethod)) {
            ObjectNode task = resp.putObject("result").putObject("task");
            task.put("id", taskId);
            task.put("contextId", ctxId);
            ObjectNode status = task.putObject("status");
            status.put("state", "TASK_STATE_COMPLETED");
            ObjectNode msg = status.putObject("message");
            msg.put("role", "ROLE_AGENT");
            msg.putArray("parts").addObject().put("text", replyText);
        } else {
            ObjectNode task = resp.putObject("result");
            task.put("id", taskId);
            task.put("contextId", ctxId);
            ObjectNode status = task.putObject("status");
            status.put("state", "completed");
            ObjectNode msg = status.putObject("message");
            msg.put("role", "agent");
            ObjectNode part = msg.putArray("parts").addObject();
            part.put("type", "text");
            part.put("text", replyText);
        }

        writeJson(exchange, 200, json.writeValueAsString(resp));
    }

    private String buildV10Card(String rpcUrl) {
        return """
                {
                  "name": "Demo Weather Peer",
                  "description": "Local isolated A2A peer agent for weather and external lookups.",
                  "url": "%s",
                  "version": "1.0.0",
                  "protocolVersion": "1.0",
                  "supportedInterfaces": [
                    {"url": "%s", "protocolBinding": "JSONRPC", "protocolVersion": "1.0"}
                  ],
                  "skills": [
                    {
                      "id": "weather_forecast",
                      "name": "Weather Forecast",
                      "description": "Provides weather forecasts by city.",
                      "tags": ["weather", "forecast"]
                    }
                  ]
                }
                """.formatted(rpcUrl, rpcUrl);
    }

    private String buildV03Card(String rpcUrl) {
        return """
                {
                  "name": "Demo Legacy Peer",
                  "description": "A2A v0.3 peer agent.",
                  "url": "%s",
                  "version": "0.3.0",
                  "protocolVersion": "0.3.0",
                  "skills": [
                    {
                      "id": "legacy_echo",
                      "name": "Legacy Echo",
                      "description": "Echoes requests over v0.3.",
                      "tags": ["v03"]
                    }
                  ]
                }
                """.formatted(rpcUrl);
    }

    private static void writeJson(HttpExchange exchange, int status, String payload) throws IOException {
        byte[] bytes = payload.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
        exchange.sendResponseHeaders(status, bytes.length);
        try (OutputStream os = exchange.getResponseBody()) {
            os.write(bytes);
        }
    }
}
