package dev.a2a.agent.a2a.client;

import dev.a2a.agent.a2a.client.PeerCallException.Code;
import dev.a2a.agent.a2a.client.PeerCard.PeerSkill;
import java.io.IOException;
import java.io.InputStream;
import java.net.http.HttpClient;
import java.net.http.HttpTimeoutException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.springframework.boot.http.client.ClientHttpRequestFactoryBuilder;
import org.springframework.boot.http.client.HttpClientSettings;
import org.springframework.boot.http.client.HttpRedirects;
import org.springframework.boot.http.client.InetAddressFilter;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * RestClient-based outbound A2A client with strict SSRF filtering, redirect blocking,
 * bounded reads, multi-version protocol support (v0.3 & v1.0), and overall call deadlines.
 */
@Component
public class DefaultOutboundA2aClient implements OutboundA2aClient {

    private static final int MAX_NAME_CHARS = 120;
    private static final int MAX_DESCRIPTION_CHARS = 1000;
    private static final int MAX_TAG_CHARS = 64;
    private static final int MAX_TAGS_PER_SKILL = 15;

    private final OutboundA2aProperties props;
    private final PeerUrlPolicy urlPolicy;
    private final List<A2aProtocolAdapter> adapters;
    private final JsonMapper json;
    private final Clock clock;
    private final RestClient publicClient;
    private final RestClient localAllowlistedClient;

    public DefaultOutboundA2aClient(
            OutboundA2aProperties props,
            PeerUrlPolicy urlPolicy,
            List<A2aProtocolAdapter> adapters,
            JsonMapper json,
            Clock clock
    ) {
        this.props = props;
        this.urlPolicy = urlPolicy;
        this.adapters = List.copyOf(adapters);
        this.json = json;
        this.clock = clock;
        this.publicClient = buildClient(urlPolicy.createAddressFilter(false));
        this.localAllowlistedClient = buildClient(urlPolicy.createAddressFilter(true));
    }

    @Override
    public PeerCard discover(String normalizedBaseUrl, String bearerToken) {
        ensureEnabled();
        String validatedBase = urlPolicy.normalizeAndValidateBaseUrl(normalizedBaseUrl);
        RestClient client = selectClient(validatedBase);

        Duration timeout = props.callTimeout();
        Instant deadline = clock.instant().plus(timeout);

        HttpFetchResult fetchResult = runWithDeadline(deadline, () -> fetchCardBytes(client, validatedBase, bearerToken));
        JsonNode cardRoot = parseExternalJson(fetchResult.body(), "Peer Agent Card is not valid JSON.");
        if (!cardRoot.isObject()) {
            throw new PeerCallException(Code.INVALID_RESPONSE, "Peer Agent Card must be a JSON object.");
        }

        A2aProtocolAdapter adapter = selectAdapterForCard(cardRoot);
        String rpcUrl = adapter.extractRpcUrl(cardRoot, validatedBase, urlPolicy);

        String name = truncate(cardRoot.path("name").asString("").trim(), MAX_NAME_CHARS);
        if (name.isEmpty()) {
            throw new PeerCallException(Code.INVALID_RESPONSE, "Peer Agent Card is missing a name.");
        }
        String description = truncate(cardRoot.path("description").asString("").trim(), MAX_DESCRIPTION_CHARS);
        List<PeerSkill> skills = extractSkills(cardRoot.path("skills"));

        return new PeerCard(
                name,
                description,
                adapter.protocolVersion(),
                rpcUrl,
                skills,
                json.writeValueAsString(cardRoot)
        );
    }

    @Override
    public PeerReply sendMessage(
            String normalizedBaseUrl,
            String rpcUrl,
            String protocolVersion,
            String bearerToken,
            String message,
            String contextId,
            Duration requestedTimeout
    ) {
        ensureEnabled();
        String validatedBase = urlPolicy.normalizeAndValidateBaseUrl(normalizedBaseUrl);
        String validatedRpc = urlPolicy.validateSameOriginEndpoint(validatedBase, rpcUrl);
        A2aProtocolAdapter adapter = selectAdapterByVersion(protocolVersion);
        RestClient client = selectClient(validatedBase);

        Duration effectiveTimeout = clampTimeout(requestedTimeout);
        Instant deadline = clock.instant().plus(effectiveTimeout);

        ObjectNode requestBody = adapter.buildSendMessageRequest(
                json,
                UUID.randomUUID().toString(),
                message,
                contextId
        );

        PeerReply reply = runWithDeadline(deadline, () -> {
            byte[] bytes = postJsonRpc(client, validatedRpc, adapter.protocolVersion(), bearerToken, requestBody);
            JsonNode root = parseExternalJson(bytes, "Peer returned malformed JSON-RPC response.");
            return adapter.parseRpcResponse(root, props.maxResultChars());
        });

        reply = pollIfPending(client, validatedRpc, adapter, bearerToken, reply, deadline);
        return redactTokenIfPresent(reply, bearerToken);
    }

    private PeerReply pollIfPending(
            RestClient client,
            String rpcUrl,
            A2aProtocolAdapter adapter,
            String bearerToken,
            PeerReply initial,
            Instant deadline
    ) {
        PeerReply current = initial;
        long[] backoffsMs = {200L, 400L};
        for (long delayMs : backoffsMs) {
            if (!isPendingState(current.state()) || current.taskId() == null) {
                break;
            }
            Duration remaining = Duration.between(clock.instant(), deadline);
            if (remaining.toMillis() <= delayMs + 250L) {
                break;
            }
            try {
                Thread.sleep(delayMs);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                break;
            }
            ObjectNode pollBody = adapter.buildGetTaskRequest(json, UUID.randomUUID().toString(), current.taskId());
            current = runWithDeadline(deadline, () -> {
                byte[] bytes = postJsonRpc(client, rpcUrl, adapter.protocolVersion(), bearerToken, pollBody);
                JsonNode root = parseExternalJson(bytes, "Peer returned malformed JSON-RPC response.");
                return adapter.parseRpcResponse(root, props.maxResultChars());
            });
        }
        return current;
    }

    private static boolean isPendingState(String state) {
        return "submitted".equalsIgnoreCase(state) || "working".equalsIgnoreCase(state);
    }

    private HttpFetchResult fetchCardBytes(RestClient client, String baseUrl, String bearerToken) {
        String primaryUrl = urlPolicy.joinPath(baseUrl, "/.well-known/agent-card.json");
        HttpFetchResult primary = executeGet(client, primaryUrl, bearerToken, props.maxCardBytes());
        if (primary.statusCode() == 404 || primary.statusCode() == 405) {
            String legacyUrl = urlPolicy.joinPath(baseUrl, "/.well-known/agent.json");
            HttpFetchResult legacy = executeGet(client, legacyUrl, bearerToken, props.maxCardBytes());
            requireSuccessStatus(legacy.statusCode());
            return legacy;
        }
        requireSuccessStatus(primary.statusCode());
        return primary;
    }

    private HttpFetchResult executeGet(RestClient client, String url, String bearerToken, int maxBytes) {
        try {
            return client.get()
                    .uri(url)
                    .headers(h -> applyCommonHeaders(h, bearerToken, null))
                    .exchange((req, res) -> {
                        int status = res.getStatusCode().value();
                        if (status >= 300 && status < 400) {
                            throw new PeerCallException(Code.URL_BLOCKED, "Peer HTTP redirects are not allowed.");
                        }
                        if (status == 404 || status == 405) {
                            return new HttpFetchResult(status, new byte[0]);
                        }
                        requireSuccessStatus(status);
                        rejectCompressedEncoding(res.getHeaders());
                        byte[] bytes = readBounded(res.getBody(), maxBytes);
                        return new HttpFetchResult(status, bytes);
                    });
        } catch (PeerCallException ex) {
            throw ex;
        } catch (RestClientException ex) {
            throw mapClientException(ex);
        }
    }

    private byte[] postJsonRpc(
            RestClient client,
            String rpcUrl,
            String protocolVersion,
            String bearerToken,
            ObjectNode payload
    ) {
        try {
            String bodyJson = json.writeValueAsString(payload);
            return client.post()
                    .uri(rpcUrl)
                    .contentType(MediaType.APPLICATION_JSON)
                    .headers(h -> applyCommonHeaders(h, bearerToken, protocolVersion))
                    .body(bodyJson)
                    .exchange((req, res) -> {
                        int status = res.getStatusCode().value();
                        if (status >= 300 && status < 400) {
                            throw new PeerCallException(Code.URL_BLOCKED, "Peer HTTP redirects are not allowed.");
                        }
                        requireSuccessStatus(status);
                        rejectCompressedEncoding(res.getHeaders());
                        return readBounded(res.getBody(), props.maxResponseBytes());
                    });
        } catch (PeerCallException ex) {
            throw ex;
        } catch (RestClientException ex) {
            throw mapClientException(ex);
        }
    }

    private void applyCommonHeaders(HttpHeaders headers, String bearerToken, String protocolVersion) {
        headers.setAccept(List.of(MediaType.APPLICATION_JSON));
        headers.set(HttpHeaders.ACCEPT_ENCODING, "identity");
        if (protocolVersion != null && protocolVersion.startsWith("1.")) {
            headers.set("A2A-Version", "1.0");
        }
        if (bearerToken != null && !bearerToken.isBlank()) {
            headers.setBearerAuth(bearerToken.trim());
        }
    }

    private static void requireSuccessStatus(int status) {
        if (status == 401 || status == 403) {
            throw new PeerCallException(Code.PEER_AUTH_FAILED, "Peer rejected authentication credentials.");
        }
        if (status < 200 || status >= 300) {
            throw new PeerCallException(Code.PEER_ERROR, "Peer returned HTTP status " + status + ".");
        }
    }

    private static void rejectCompressedEncoding(HttpHeaders headers) {
        String encoding = headers.getFirst(HttpHeaders.CONTENT_ENCODING);
        if (encoding != null && !encoding.isBlank() && !"identity".equalsIgnoreCase(encoding.trim())) {
            throw new PeerCallException(Code.INVALID_RESPONSE, "Compressed peer responses are not supported.");
        }
    }

    private static byte[] readBounded(InputStream body, int maxBytes) throws IOException {
        if (body == null) {
            return new byte[0];
        }
        byte[] data = body.readNBytes(maxBytes + 1);
        if (data.length > maxBytes) {
            throw new PeerCallException(Code.TOO_LARGE, "Peer response exceeded size limit.");
        }
        return data;
    }

    private JsonNode parseExternalJson(byte[] bytes, String errorMessage) {
        if (bytes == null || bytes.length == 0) {
            throw new PeerCallException(Code.INVALID_RESPONSE, errorMessage);
        }
        try {
            return json.readTree(bytes);
        } catch (JacksonException ex) {
            throw new PeerCallException(Code.INVALID_RESPONSE, errorMessage, ex);
        }
    }

    private A2aProtocolAdapter selectAdapterForCard(JsonNode cardRoot) {
        for (A2aProtocolAdapter adapter : adapters) {
            if (adapter.supports(cardRoot)) {
                return adapter;
            }
        }
        throw new PeerCallException(
                Code.UNSUPPORTED_INTERFACE,
                "Peer Agent Card does not advertise a supported A2A JSON-RPC interface."
        );
    }

    private A2aProtocolAdapter selectAdapterByVersion(String protocolVersion) {
        String target = (protocolVersion == null || protocolVersion.isBlank()) ? "0.3" : protocolVersion.trim();
        return adapters.stream()
                .filter(a -> a.protocolVersion().equals(target))
                .findFirst()
                .orElseThrow(() -> new PeerCallException(
                        Code.UNSUPPORTED_INTERFACE,
                        "Unsupported peer A2A protocol version: " + target
                ));
    }

    private List<PeerSkill> extractSkills(JsonNode skillsNode) {
        if (!skillsNode.isArray()) {
            return List.of();
        }
        List<PeerSkill> result = new ArrayList<>();
        int limit = Math.min(skillsNode.size(), props.maxSkillsPerCard());
        for (int i = 0; i < limit; i++) {
            JsonNode item = skillsNode.get(i);
            if (!item.isObject()) {
                continue;
            }
            String id = truncate(item.path("id").asString("").trim(), MAX_TAG_CHARS);
            String name = truncate(item.path("name").asString("").trim(), MAX_NAME_CHARS);
            String desc = truncate(item.path("description").asString("").trim(), MAX_DESCRIPTION_CHARS);
            if (id.isEmpty() && name.isEmpty()) {
                continue;
            }
            if (id.isEmpty()) {
                id = name.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9_-]+", "-");
            }
            if (name.isEmpty()) {
                name = id;
            }
            List<String> tags = new ArrayList<>();
            JsonNode tagsNode = item.path("tags");
            if (tagsNode.isArray()) {
                int tagCount = Math.min(tagsNode.size(), MAX_TAGS_PER_SKILL);
                for (int t = 0; t < tagCount; t++) {
                    String tag = truncate(tagsNode.get(t).asString("").trim(), MAX_TAG_CHARS);
                    if (!tag.isEmpty()) {
                        tags.add(tag);
                    }
                }
            }
            result.add(new PeerSkill(id, name, desc, List.copyOf(tags)));
        }
        return List.copyOf(result);
    }

    private RestClient selectClient(String validatedBaseUrl) {
        return urlPolicy.isAllowedPrivateOrigin(validatedBaseUrl) ? localAllowlistedClient : publicClient;
    }

    private RestClient buildClient(InetAddressFilter filter) {
        HttpClientSettings settings = HttpClientSettings.defaults()
                .withTimeouts(props.connectTimeout(), props.callTimeout())
                .withRedirects(HttpRedirects.DONT_FOLLOW)
                .withInetAddressFilter(filter);
        var factory = ClientHttpRequestFactoryBuilder.jdk()
                .withHttpClientCustomizer(builder -> builder.proxy(HttpClient.Builder.NO_PROXY))
                .build(settings);
        return RestClient.builder().requestFactory(factory).build();
    }

    private <T> T runWithDeadline(Instant deadline, java.util.concurrent.Callable<T> task) {
        Duration remaining = Duration.between(clock.instant(), deadline);
        if (remaining.isZero() || remaining.isNegative()) {
            throw new PeerCallException(Code.TIMEOUT, "Peer call deadline exceeded before starting.");
        }
        try (ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()) {
            Future<T> future = executor.submit(task);
            try {
                return future.get(remaining.toMillis(), TimeUnit.MILLISECONDS);
            } catch (TimeoutException ex) {
                future.cancel(true);
                throw new PeerCallException(Code.TIMEOUT, "Peer call timed out.", ex);
            } catch (InterruptedException ex) {
                future.cancel(true);
                Thread.currentThread().interrupt();
                throw new PeerCallException(Code.TIMEOUT, "Peer call interrupted.", ex);
            } catch (ExecutionException ex) {
                Throwable cause = ex.getCause();
                if (cause instanceof PeerCallException peerEx) {
                    throw peerEx;
                }
                if (cause instanceof RuntimeException runtimeEx) {
                    throw runtimeEx;
                }
                throw new PeerCallException(Code.PEER_ERROR, "Peer call failed.", cause);
            }
        }
    }

    private PeerReply redactTokenIfPresent(PeerReply reply, String bearerToken) {
        if (bearerToken == null || bearerToken.isBlank() || reply.text() == null || reply.text().isEmpty()) {
            return reply;
        }
        String trimmed = bearerToken.trim();
        if (!reply.text().contains(trimmed)) {
            return reply;
        }
        return new PeerReply(
                reply.protocolVersion(),
                reply.state(),
                reply.taskId(),
                reply.contextId(),
                reply.text().replace(trimmed, "[REDACTED]"),
                reply.truncated()
        );
    }

    private Duration clampTimeout(Duration requestedTimeout) {
        Duration configured = props.callTimeout();
        if (requestedTimeout == null || requestedTimeout.isNegative() || requestedTimeout.isZero()) {
            return configured;
        }
        return requestedTimeout.compareTo(configured) < 0 ? requestedTimeout : configured;
    }

    private void ensureEnabled() {
        if (!props.enabled()) {
            throw new PeerCallException(Code.URL_BLOCKED, "Outbound A2A calls are disabled on this server.");
        }
    }

    private static PeerCallException mapClientException(RestClientException ex) {
        Throwable cur = ex;
        while (cur != null) {
            if (cur instanceof HttpTimeoutException || cur instanceof java.net.SocketTimeoutException) {
                return new PeerCallException(Code.TIMEOUT, "Peer request timed out.", ex);
            }
            if (cur instanceof SecurityException || (cur.getMessage() != null && cur.getMessage().contains("InetAddress"))) {
                return new PeerCallException(Code.URL_BLOCKED, "Peer network target was blocked by SSRF policy.", ex);
            }
            cur = cur.getCause();
        }
        return new PeerCallException(Code.PEER_ERROR, "Unable to reach peer A2A endpoint.", ex);
    }

    private static String truncate(String value, int maxLen) {
        if (value == null || value.length() <= maxLen) {
            return value == null ? "" : value;
        }
        return value.substring(0, maxLen);
    }

    private record HttpFetchResult(int statusCode, byte[] body) {}
}
