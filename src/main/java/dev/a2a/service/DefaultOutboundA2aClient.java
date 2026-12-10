package dev.a2a.service;

import dev.a2a.config.A2aOutboundProperties;
import dev.a2a.dto.PeerCard;
import dev.a2a.dto.PeerReply;
import dev.a2a.dto.PeerSkillDto;
import dev.a2a.entity.PeerProtocolVersion;
import dev.a2a.exception.PeerCallException;
import dev.a2a.exception.PeerCallException.Code;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.SocketTimeoutException;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.http.client.ClientHttpRequestFactoryBuilder;
import org.springframework.boot.http.client.HttpClientSettings;
import org.springframework.boot.http.client.HttpRedirects;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * Spring Boot 4.2 {@link RestClient}-based outbound A2A client supporting both A2A v0.3 and v1.0.
 *
 * <p>Security controls:
 * <ul>
 *   <li>Connection-time SSRF filtering via {@link PeerUrlPolicy#isAllowedAddress}.</li>
 *   <li>Redirects disabled ({@link HttpRedirects#DONT_FOLLOW}); any 3xx response fails with {@link Code#REDIRECT_BLOCKED}.</li>
 *   <li>Bounded response body reads ({@code a2a.outbound.max-response-bytes}) to defeat body/zip bombs.</li>
 *   <li>Rejects {@code text/event-stream} responses explicitly ({@link Code#UNSUPPORTED_STREAMING}).</li>
 *   <li>Parses untrusted peer payloads via {@link JsonNode} so Jackson 3's global strict mode cannot fail on peer extensions.</li>
 * </ul>
 */
@Component
public class DefaultOutboundA2aClient implements OutboundA2aClient {

    private static final Logger log = LoggerFactory.getLogger(DefaultOutboundA2aClient.class);

    private static final String PRIMARY_CARD_PATH = "/.well-known/agent-card.json";
    private static final String LEGACY_CARD_PATH = "/.well-known/agent.json";
    private static final int MAX_SKILLS = 50;
    private static final int MAX_NAME_CHARS = 120;
    private static final int MAX_DESCRIPTION_CHARS = 1_000;
    private static final int MAX_TAG_CHARS = 64;
    private static final int MAX_POLL_ATTEMPTS = 3;
    private static final long POLL_DELAY_MS = 500L;

    private final RestClient restClient;
    private final PeerUrlPolicy urlPolicy;
    private final JsonMapper jsonMapper;
    private final int maxResponseBytes;

    public DefaultOutboundA2aClient(A2aOutboundProperties props, PeerUrlPolicy urlPolicy) {
        this.urlPolicy = urlPolicy;
        this.maxResponseBytes = props.maxResponseBytes();
        // Dedicated JsonMapper used purely for JsonNode reading/writing of untrusted peer payloads.
        this.jsonMapper = JsonMapper.builder().build();

        HttpClientSettings settings = HttpClientSettings.defaults()
                .withRedirects(HttpRedirects.DONT_FOLLOW)
                .withConnectTimeout(Duration.ofMillis(props.connectTimeoutMs()))
                .withReadTimeout(Duration.ofMillis(props.readTimeoutMs()))
                .withInetAddressFilter(urlPolicy::isAllowedAddress);

        this.restClient = RestClient.builder()
                .requestFactory(ClientHttpRequestFactoryBuilder.detect().build(settings))
                .build();
    }

    /**
     * {@inheritDoc}
     *
     * <p>Annotated with {@link Propagation#NEVER} to guarantee no database transaction or connection
     * is ever held open while performing outbound network I/O.
     */
    @Override
    @Transactional(propagation = Propagation.NEVER)
    public PeerCard discover(String normalizedBaseUrl, String bearerToken) {
        String safeBase = urlPolicy.normalizeAndValidateBaseUrl(normalizedBaseUrl);
        HttpPayload payload = getJson(safeBase + PRIMARY_CARD_PATH, bearerToken);
        if (payload.statusCode() == 404) {
            payload = getJson(safeBase + LEGACY_CARD_PATH, bearerToken);
        }
        ensureSuccessStatus(payload.statusCode());
        JsonNode root = parseJsonObject(payload.body());
        return parseAgentCard(safeBase, root);
    }

    /**
     * {@inheritDoc}
     *
     * <p>Annotated with {@link Propagation#NEVER} to guarantee no database transaction is held open
     * during outbound HTTP calls or polling.
     */
    @Override
    @Transactional(propagation = Propagation.NEVER)
    public PeerReply sendMessage(PeerTarget target, String text, String contextId) {
        String rpcUrl = urlPolicy.validateCardRpcUrl(target.baseUrl(), target.rpcUrl());
        PeerProtocolVersion dialect = target.protocol() == PeerProtocolVersion.V1_0
                ? PeerProtocolVersion.V1_0
                : PeerProtocolVersion.V0_3;

        String requestId = UUID.randomUUID().toString();
        ObjectNode requestBody = buildSendMessageRequest(dialect, requestId, text, contextId);
        JsonNode result = postJsonRpc(rpcUrl, dialect, target.bearerToken(), requestId, requestBody);
        PeerReply reply = parseSendResult(result);

        // Poll GetTask a bounded number of times if peer returned an in-progress task state.
        int attempts = 0;
        while (isInProgressState(reply.state())
                && reply.taskId() != null
                && !reply.taskId().isBlank()
                && attempts < MAX_POLL_ATTEMPTS) {
            attempts++;
            sleepQuietly(POLL_DELAY_MS);
            String pollId = UUID.randomUUID().toString();
            ObjectNode pollBody = buildGetTaskRequest(dialect, pollId, reply.taskId());
            JsonNode pollResult = postJsonRpc(rpcUrl, dialect, target.bearerToken(), pollId, pollBody);
            reply = parseSendResult(pollResult);
        }

        if (isInProgressState(reply.state())) {
            throw new PeerCallException(Code.TASK_INCOMPLETE, "Peer task is still processing.");
        }
        if (reply.text() == null || reply.text().isBlank()) {
            throw new PeerCallException(Code.EMPTY_REPLY, "Peer returned an empty reply.");
        }
        return reply;
    }

    private HttpPayload getJson(String url, String bearerToken) {
        try {
            return restClient
                    .get()
                    .uri(url)
                    .headers(headers -> applyCommonHeaders(headers, bearerToken, null))
                    .exchange((req, res) -> readHttpResponse(res));
        } catch (PeerCallException ex) {
            throw ex;
        } catch (RestClientException ex) {
            throw mapTransportException(ex);
        }
    }

    private JsonNode postJsonRpc(
            String rpcUrl,
            PeerProtocolVersion dialect,
            String bearerToken,
            String expectedId,
            ObjectNode body) {
        String serialized = jsonMapper.writeValueAsString(body);
        HttpPayload payload;
        try {
            payload = restClient
                    .post()
                    .uri(rpcUrl)
                    .contentType(MediaType.APPLICATION_JSON)
                    .headers(headers -> applyCommonHeaders(headers, bearerToken, dialect))
                    .body(serialized)
                    .exchange((req, res) -> readHttpResponse(res));
        } catch (PeerCallException ex) {
            throw ex;
        } catch (RestClientException ex) {
            throw mapTransportException(ex);
        }

        ensureSuccessStatus(payload.statusCode());
        JsonNode root = parseJsonObject(payload.body());

        if (!"2.0".equals(root.path("jsonrpc").asString(""))) {
            throw new PeerCallException(Code.PROTOCOL_ERROR, "Peer response is not valid JSON-RPC 2.0.");
        }
        String responseId = root.has("id") && !root.get("id").isNull() ? root.get("id").asString("") : "";
        if (!expectedId.equals(responseId)) {
            throw new PeerCallException(Code.PROTOCOL_ERROR, "Peer JSON-RPC response id does not match request.");
        }
        boolean hasResult = root.has("result") && !root.get("result").isNull();
        boolean hasError = root.has("error") && !root.get("error").isNull();
        if (hasError == hasResult) {
            throw new PeerCallException(Code.PROTOCOL_ERROR, "Peer JSON-RPC response must contain either result or error.");
        }
        if (hasError) {
            int errCode = root.path("error").path("code").asInt(0);
            log.warn("Peer returned JSON-RPC error code={}", errCode);
            throw new PeerCallException(Code.REMOTE_ERROR, "Peer rejected the request.");
        }
        return root.get("result");
    }

    private HttpPayload readHttpResponse(org.springframework.http.client.ClientHttpResponse response)
            throws IOException {
        int status = response.getStatusCode().value();
        if (status >= 300 && status < 400) {
            throw new PeerCallException(Code.REDIRECT_BLOCKED, "Peer attempted an HTTP redirect, which is blocked.");
        }
        MediaType contentType = response.getHeaders().getContentType();
        if (contentType != null && MediaType.TEXT_EVENT_STREAM.isCompatibleWith(contentType)) {
            throw new PeerCallException(Code.UNSUPPORTED_STREAMING, "Peer returned streaming SSE response, which is unsupported.");
        }
        byte[] bytes = readBounded(response.getBody(), maxResponseBytes);
        return new HttpPayload(status, new String(bytes, StandardCharsets.UTF_8));
    }

    /**
     * Reads at most {@code maxBytes} from the response stream to prevent memory exhaustion.
     */
    static byte[] readBounded(InputStream in, int maxBytes) throws IOException {
        if (in == null) {
            return new byte[0];
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        int total = 0;
        int read;
        while ((read = in.read(buffer)) != -1) {
            total += read;
            if (total > maxBytes) {
                throw new PeerCallException(Code.TOO_LARGE, "Peer response exceeded maximum allowed size.");
            }
            out.write(buffer, 0, read);
        }
        return out.toByteArray();
    }

    private PeerCard parseAgentCard(String normalizedBaseUrl, JsonNode root) {
        String name = truncate(PeerOutputSanitizer.sanitize(root.path("name").asString("")), MAX_NAME_CHARS);
        if (name.isEmpty()) {
            name = urlPolicy.extractHostName(normalizedBaseUrl);
        }
        String description = truncate(
                PeerOutputSanitizer.sanitize(root.path("description").asString("")), MAX_DESCRIPTION_CHARS);

        // Detect A2A v1.0 (supportedInterfaces array) vs v0.3 (top-level url).
        PeerProtocolVersion detected = PeerProtocolVersion.V0_3;
        String candidateRpcUrl = null;
        JsonNode supportedInterfaces = root.path("supportedInterfaces");
        if (supportedInterfaces.isArray() && !supportedInterfaces.isEmpty()) {
            detected = PeerProtocolVersion.V1_0;
            for (JsonNode iface : supportedInterfaces) {
                String u = iface.path("url").asString("");
                if (!u.isBlank()) {
                    candidateRpcUrl = u;
                    break;
                }
            }
        } else {
            candidateRpcUrl = root.path("url").asString("");
            String protoVer = root.path("protocolVersion").asString("");
            if (protoVer.startsWith("1.")) {
                detected = PeerProtocolVersion.V1_0;
            }
        }

        String validatedRpcUrl = urlPolicy.validateCardRpcUrl(normalizedBaseUrl, candidateRpcUrl);
        List<PeerSkillDto> skills = parseSkills(root.path("skills"));
        String unsupportedAuth = detectUnsupportedAuth(root);
        return new PeerCard(name, description.isEmpty() ? null : description, validatedRpcUrl, detected, skills, unsupportedAuth);
    }

    private List<PeerSkillDto> parseSkills(JsonNode skillsNode) {
        if (!skillsNode.isArray()) {
            return List.of();
        }
        List<PeerSkillDto> skills = new ArrayList<>();
        for (JsonNode node : skillsNode) {
            if (skills.size() >= MAX_SKILLS) {
                break;
            }
            String id = truncate(PeerOutputSanitizer.sanitize(node.path("id").asString("")), 80);
            String name = truncate(PeerOutputSanitizer.sanitize(node.path("name").asString("")), MAX_NAME_CHARS);
            if (id.isEmpty() && name.isEmpty()) {
                continue;
            }
            if (name.isEmpty()) {
                name = id;
            }
            String desc = truncate(
                    PeerOutputSanitizer.sanitize(node.path("description").asString("")), MAX_DESCRIPTION_CHARS);
            List<String> tags = new ArrayList<>();
            JsonNode tagsNode = node.path("tags");
            if (tagsNode.isArray()) {
                for (JsonNode t : tagsNode) {
                    if (tags.size() >= 15) {
                        break;
                    }
                    String cleanTag = truncate(PeerOutputSanitizer.sanitize(t.asString("")), MAX_TAG_CHARS);
                    if (!cleanTag.isEmpty()) {
                        tags.add(cleanTag);
                    }
                }
            }
            skills.add(new PeerSkillDto(id.isEmpty() ? name : id, name, desc.isEmpty() ? null : desc, tags));
        }
        return skills;
    }

    /**
     * Checks whether the Agent Card requires an authentication scheme other than HTTP Bearer.
     */
    private String detectUnsupportedAuth(JsonNode root) {
        JsonNode securitySchemes = root.path("securitySchemes");
        if (securitySchemes.isObject() && !securitySchemes.isEmpty()) {
            boolean hasBearer = false;
            String firstUnsupported = null;
            Iterator<Map.Entry<String, JsonNode>> fields = securitySchemes.properties().iterator();
            while (fields.hasNext()) {
                Map.Entry<String, JsonNode> entry = fields.next();
                JsonNode scheme = entry.getValue();
                String type = scheme.path("type").asString("").toLowerCase(Locale.ROOT);
                String httpScheme = scheme.path("scheme").asString("").toLowerCase(Locale.ROOT);
                if (("http".equals(type) && "bearer".equals(httpScheme)) || "bearer".equals(type)) {
                    hasBearer = true;
                } else if (firstUnsupported == null && !type.isEmpty()) {
                    firstUnsupported = type;
                }
            }
            if (!hasBearer && firstUnsupported != null) {
                return firstUnsupported;
            }
        }
        return null;
    }

    private ObjectNode buildSendMessageRequest(
            PeerProtocolVersion dialect, String requestId, String text, String contextId) {
        ObjectNode root = jsonMapper.createObjectNode();
        root.put("jsonrpc", "2.0");
        root.put("id", requestId);

        ObjectNode params = root.putObject("params");
        ObjectNode message = params.putObject("message");
        message.put("messageId", UUID.randomUUID().toString());
        if (contextId != null && !contextId.isBlank()) {
            message.put("contextId", contextId.strip());
        }

        ArrayNode parts = message.putArray("parts");
        ObjectNode textPart = parts.addObject();
        textPart.put("text", text);

        ObjectNode config = params.putObject("configuration");
        if (dialect == PeerProtocolVersion.V1_0) {
            root.put("method", "SendMessage");
            message.put("role", "ROLE_USER");
            config.put("returnImmediately", false);
        } else {
            root.put("method", "message/send");
            message.put("kind", "message");
            message.put("role", "user");
            textPart.put("kind", "text");
            config.put("blocking", true);
        }
        return root;
    }

    private ObjectNode buildGetTaskRequest(PeerProtocolVersion dialect, String requestId, String taskId) {
        ObjectNode root = jsonMapper.createObjectNode();
        root.put("jsonrpc", "2.0");
        root.put("id", requestId);
        root.put("method", dialect == PeerProtocolVersion.V1_0 ? "GetTask" : "tasks/get");
        ObjectNode params = root.putObject("params");
        params.put("id", taskId);
        return root;
    }

    /**
     * Parses both A2A v0.3 ({@code result.kind = "task"|"message"}) and v1.0 ({@code result.task}/{@code result.message})
     * responses into a unified {@link PeerReply}.
     */
    static PeerReply parseSendResult(JsonNode result) {
        if (result == null || !result.isObject()) {
            throw new PeerCallException(Code.PROTOCOL_ERROR, "Peer returned a non-object JSON-RPC result.");
        }

        // Unwrap v1.0 wrapper {"task": {...}} or {"message": {...}} if present.
        JsonNode taskNode = result.has("task") && result.get("task").isObject() ? result.get("task") : null;
        JsonNode messageNode = result.has("message") && result.get("message").isObject() ? result.get("message") : null;

        if (taskNode == null && messageNode == null) {
            String kind = result.path("kind").asString("").toLowerCase(Locale.ROOT);
            if ("message".equals(kind) || (result.has("parts") && !result.has("status"))) {
                messageNode = result;
            } else {
                taskNode = result;
            }
        }

        if (messageNode != null) {
            String ctxId = textOrNull(messageNode.path("contextId"));
            String text = extractPartsText(messageNode.path("parts"));
            return new PeerReply(null, ctxId, "completed", text);
        }

        String taskId = textOrNull(taskNode.path("id"));
        String ctxId = textOrNull(taskNode.path("contextId"));
        String state = normalizeState(taskNode.path("status").path("state").asString("completed"));

        // Prefer artifacts[].parts text; fall back to status.message.parts.
        String text = extractArtifactsText(taskNode.path("artifacts"));
        if (text.isEmpty()) {
            text = extractPartsText(taskNode.path("status").path("message").path("parts"));
        }
        return new PeerReply(taskId, ctxId, state, text);
    }

    private static String extractArtifactsText(JsonNode artifacts) {
        if (!artifacts.isArray()) {
            return "";
        }
        List<String> chunks = new ArrayList<>();
        for (JsonNode artifact : artifacts) {
            String partText = extractPartsText(artifact.path("parts"));
            if (!partText.isEmpty()) {
                chunks.add(partText);
            }
        }
        return String.join("\n", chunks).strip();
    }

    private static String extractPartsText(JsonNode parts) {
        if (!parts.isArray()) {
            return "";
        }
        List<String> chunks = new ArrayList<>();
        for (JsonNode part : parts) {
            if (part.has("text") && !part.get("text").isNull()) {
                String t = PeerOutputSanitizer.sanitize(part.get("text").asString(""));
                if (!t.isEmpty()) {
                    chunks.add(t);
                }
            } else {
                chunks.add("[non-text part omitted]");
            }
        }
        return String.join("\n", chunks).strip();
    }

    /**
     * Normalizes A2A task state strings across v0.3 ({@code completed}, {@code input-required})
     * and v1.0 ({@code TASK_STATE_COMPLETED}, {@code TASK_STATE_INPUT_REQUIRED}).
     */
    static String normalizeState(String rawState) {
        if (rawState == null || rawState.isBlank()) {
            return "completed";
        }
        String normalized = rawState.strip().toLowerCase(Locale.ROOT);
        if (normalized.startsWith("task_state_")) {
            normalized = normalized.substring("task_state_".length());
        }
        return normalized.replace('_', '-');
    }

    private static boolean isInProgressState(String state) {
        return "submitted".equals(state) || "working".equals(state);
    }

    private void applyCommonHeaders(HttpHeaders headers, String bearerToken, PeerProtocolVersion dialect) {
        headers.setAccept(List.of(MediaType.APPLICATION_JSON));
        if (bearerToken != null && !bearerToken.isBlank()) {
            headers.setBearerAuth(bearerToken);
        }
        if (dialect == PeerProtocolVersion.V1_0) {
            headers.set("A2A-Version", "1.0");
        }
    }

    private void ensureSuccessStatus(int statusCode) {
        if (statusCode < 200 || statusCode >= 300) {
            throw new PeerCallException(Code.HTTP_ERROR, "Peer returned HTTP status " + statusCode + ".");
        }
    }

    private JsonNode parseJsonObject(String rawBody) {
        try {
            JsonNode node = jsonMapper.readTree(rawBody);
            if (node == null || !node.isObject()) {
                throw new PeerCallException(Code.PROTOCOL_ERROR, "Peer response is not a JSON object.");
            }
            return node;
        } catch (JacksonException ex) {
            throw new PeerCallException(Code.PROTOCOL_ERROR, "Peer returned malformed JSON.", ex);
        }
    }

    private PeerCallException mapTransportException(RestClientException ex) {
        Throwable cursor = ex;
        while (cursor != null) {
            if (cursor instanceof PeerCallException pce) {
                return pce;
            }
            if (cursor instanceof SocketTimeoutException || cursor instanceof HttpTimeoutException) {
                return new PeerCallException(Code.TIMEOUT, "Peer request timed out.", ex);
            }
            String msg = cursor.getMessage();
            if (msg != null && msg.toLowerCase(Locale.ROOT).contains("filter")) {
                return new PeerCallException(Code.BLOCKED_HOST, "Peer host was blocked by SSRF policy.", ex);
            }
            cursor = cursor.getCause();
        }
        return new PeerCallException(Code.UNREACHABLE, "Unable to reach peer agent.", ex);
    }

    private static String textOrNull(JsonNode node) {
        if (node == null || node.isMissingNode() || node.isNull()) {
            return null;
        }
        String s = PeerOutputSanitizer.sanitize(node.asString(""));
        return s.isEmpty() ? null : s;
    }

    private static String truncate(String s, int max) {
        if (s == null) {
            return "";
        }
        return s.length() <= max ? s : s.substring(0, max);
    }

    private static void sleepQuietly(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new PeerCallException(Code.TIMEOUT, "Interrupted while polling peer task.", ex);
        }
    }

    private record HttpPayload(int statusCode, String body) {}
}
