package dev.a2a.agent.peer;

import dev.a2a.agent.a2a.client.OutboundA2aClient;
import dev.a2a.agent.a2a.client.PeerCallException;
import dev.a2a.agent.a2a.client.PeerCallException.Code;
import dev.a2a.agent.a2a.client.PeerCard;
import dev.a2a.agent.a2a.client.PeerReply;
import dev.a2a.agent.a2a.client.PeerUrlPolicy;
import dev.a2a.agent.peer.PeerAgentDtos.AskPeerRequest;
import dev.a2a.agent.peer.PeerAgentDtos.AskPeerResponse;
import dev.a2a.agent.peer.PeerAgentDtos.CreatePeerRequest;
import dev.a2a.agent.peer.PeerAgentDtos.PeerAgentView;
import dev.a2a.agent.peer.PeerAgentDtos.PeerSkillView;
import dev.a2a.agent.peer.PeerAgentDtos.UpdatePeerRequest;
import dev.a2a.common.BadRequestException;
import dev.a2a.common.ConflictException;
import dev.a2a.common.NotFoundException;
import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionOperations;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Manages registered peer A2A agents, non-transactional card discovery, and delegated queries.
 */
@Service
public class PeerAgentService {

    private static final int MAX_TAGS = 10;
    private static final Pattern TAG_SLUG = Pattern.compile("^[a-z0-9][a-z0-9-]{0,31}$");

    private final PeerAgentRepository repository;
    private final PeerUrlPolicy urlPolicy;
    private final PeerTokenCipher cipher;
    private final OutboundA2aClient client;
    private final JsonMapper json;
    private final Clock clock;
    private final TransactionOperations tx;
    private final String selfPublicUrl;

    @Autowired
    public PeerAgentService(
            PeerAgentRepository repository,
            PeerUrlPolicy urlPolicy,
            PeerTokenCipher cipher,
            OutboundA2aClient client,
            JsonMapper json,
            Clock clock,
            PlatformTransactionManager txManager,
            @Value("${app.a2a.public-url:http://localhost:8080}") String selfPublicUrl
    ) {
        this(
                repository,
                urlPolicy,
                cipher,
                client,
                json,
                clock,
                new TransactionTemplate(txManager),
                selfPublicUrl
        );
    }

    public PeerAgentService(
            PeerAgentRepository repository,
            PeerUrlPolicy urlPolicy,
            PeerTokenCipher cipher,
            OutboundA2aClient client,
            JsonMapper json,
            Clock clock,
            TransactionOperations tx,
            String selfPublicUrl
    ) {
        this.repository = repository;
        this.urlPolicy = urlPolicy;
        this.cipher = cipher;
        this.client = client;
        this.json = json;
        this.clock = clock;
        this.tx = tx;
        this.selfPublicUrl = selfPublicUrl == null ? "" : selfPublicUrl.trim().replaceAll("/+$", "");
    }

    @Transactional(readOnly = true)
    public List<PeerAgentView> listAll() {
        return repository.findAllByOrderByNameAsc().stream()
                .map(this::toView)
                .toList();
    }

    @Transactional(readOnly = true)
    public List<PeerAgentView> listEnabled() {
        return repository.findByEnabledTrueOrderByNameAsc().stream()
                .map(this::toView)
                .toList();
    }

    /**
     * Centralized eligibility filter for LLM peer selection:
     * enabled == true, status == READY, non-blank rpcUrl, and allowed by allowedPeerIds.
     * allowedPeerIds == null means all eligible peers are allowed; empty set means none.
     */
    @Transactional(readOnly = true)
    public List<PeerAgentView> listEligible(Set<UUID> allowedPeerIds) {
        if (allowedPeerIds != null && allowedPeerIds.isEmpty()) {
            return List.of();
        }
        return repository.findTop200ByEnabledTrueAndStatusOrderByNameAsc(PeerStatus.READY).stream()
                .filter(p -> p.getRpcUrl() != null && !p.getRpcUrl().isBlank())
                .filter(p -> allowedPeerIds == null || allowedPeerIds.contains(p.getId()))
                .map(this::toView)
                .toList();
    }

    @Transactional(readOnly = true)
    public PeerAgentView getById(UUID id) {
        return toView(findOrThrow(id));
    }

    @Transactional
    public PeerAgentView create(CreatePeerRequest request) {
        String name = normalizeName(request.name());
        String baseUrl = validateNotSelf(urlPolicy.normalizeAndValidateBaseUrl(request.baseUrl()));
        if (repository.existsByNameIgnoreCase(name)) {
            throw new ConflictException("A peer agent named '" + name + "' already exists.");
        }

        UUID id = UUID.randomUUID();
        boolean enabled = request.enabled() == null || request.enabled();
        PeerCategory category = PeerCategory.parseOrDefault(request.category(), PeerCategory.GENERAL);
        String tagsCsv = normalizeTagsToCsv(request.tags());
        PeerAgent peer = new PeerAgent(id, name, baseUrl, enabled);
        peer.setCategory(category);
        peer.setTagsCsv(tagsCsv);
        if (request.bearerToken() != null && !request.bearerToken().isBlank()) {
            peer.setTokenCiphertext(cipher.encrypt(id, originOf(baseUrl), request.bearerToken()));
        }
        PeerAgent saved = repository.save(peer);
        repository.flush();
        return toView(saved);
    }

    @Transactional
    public PeerAgentView update(UUID id, UpdatePeerRequest request) {
        PeerAgent peer = findOrThrow(id);
        if (!Objects.equals(peer.getVersion(), request.version())) {
            throw new ConflictException("Peer agent was modified by another request. Please refresh and retry.");
        }

        String name = normalizeName(request.name());
        if (repository.existsByNameIgnoreCaseAndIdNot(name, id)) {
            throw new ConflictException("A peer agent named '" + name + "' already exists.");
        }

        String oldOrigin = originOf(peer.getBaseUrl());
        String newBaseUrl = validateNotSelf(urlPolicy.normalizeAndValidateBaseUrl(request.baseUrl()));
        String newOrigin = originOf(newBaseUrl);
        boolean baseUrlChanged = !newBaseUrl.equals(peer.getBaseUrl());
        boolean originChanged = !oldOrigin.equals(newOrigin);

        boolean clearToken = Boolean.TRUE.equals(request.clearToken());
        boolean hasNewToken = request.bearerToken() != null && !request.bearerToken().isBlank();
        if (originChanged && peer.getTokenCiphertext() != null && !clearToken && !hasNewToken) {
            throw new BadRequestException(
                    "Re-enter or clear the bearer token when changing the peer origin."
            );
        }

        peer.setName(name);
        peer.setBaseUrl(newBaseUrl);
        if (request.enabled() != null) {
            peer.setEnabled(request.enabled());
        }
        if (request.category() != null) {
            peer.setCategory(PeerCategory.parseOrDefault(request.category(), PeerCategory.GENERAL));
        }
        if (request.tags() != null) {
            peer.setTagsCsv(normalizeTagsToCsv(request.tags()));
        }

        if (clearToken) {
            peer.setTokenCiphertext(null);
        } else if (hasNewToken) {
            peer.setTokenCiphertext(cipher.encrypt(id, newOrigin, request.bearerToken()));
        }

        if (baseUrlChanged) {
            peer.setCardJson(null);
            peer.setRpcUrl(null);
            peer.setProtocolVersion(null);
            peer.setLastSyncedAt(null);
            peer.setLastSyncAttemptAt(null);
            peer.setLastErrorCode(null);
            peer.setStatus(PeerStatus.NEVER_SYNCED);
        }

        PeerAgent saved = repository.save(peer);
        repository.flush();
        return toView(saved);
    }

    @Transactional
    public void delete(UUID id, long version) {
        PeerAgent peer = findOrThrow(id);
        if (!Objects.equals(peer.getVersion(), version)) {
            throw new ConflictException("Peer agent was modified by another request. Please refresh and retry.");
        }
        repository.delete(peer);
    }

    /**
     * Discovers a peer's Agent Card outside any database transaction, then commits the result
     * in a short transaction if the peer version, baseUrl, and credential did not change.
     */
    public PeerAgentView refresh(UUID id) {
        PeerSnapshot snapshot = tx.execute(status -> loadSnapshot(id, false));
        if (snapshot == null) {
            throw new NotFoundException("Peer agent not found: " + id);
        }

        PeerCard card = null;
        PeerCallException failure = null;
        try {
            card = client.discover(snapshot.baseUrl(), snapshot.bearerToken());
        } catch (PeerCallException ex) {
            failure = ex;
        }

        final PeerCard discoveredCard = card;
        final PeerCallException discoveryError = failure;
        PeerAgentView updated = tx.execute(status -> applyRefreshResult(snapshot, discoveredCard, discoveryError));
        if (discoveryError != null) {
            throw discoveryError;
        }
        return updated;
    }

    /**
     * Sends a message to an enabled, discovered peer agent outside any database transaction.
     */
    public PeerReply askPeer(UUID id, String message, String contextId, Duration timeout) {
        PeerSnapshot snapshot = tx.execute(status -> loadSnapshot(id, true));
        if (snapshot == null) {
            throw new NotFoundException("Peer agent not found: " + id);
        }
        if (snapshot.status() != PeerStatus.READY || snapshot.rpcUrl() == null || snapshot.rpcUrl().isBlank()) {
            throw new PeerCallException(
                    Code.INVALID_RESPONSE,
                    "Peer agent has not been discovered yet. Run discovery before delegating requests."
            );
        }
        return client.sendMessage(
                snapshot.baseUrl(),
                snapshot.rpcUrl(),
                snapshot.protocolVersion(),
                snapshot.bearerToken(),
                message,
                contextId,
                timeout
        );
    }

    /**
     * Direct UI helper to query a discovered peer outside LLM orchestration without tainting conversations.
     * Sanitizes bidi/control characters from the untrusted peer reply.
     */
    public AskPeerResponse askPeerDirect(UUID id, AskPeerRequest request) {
        if (request == null || request.message() == null || request.message().isBlank()) {
            throw new BadRequestException("Message is required.");
        }
        String ctx = request.contextId() == null || request.contextId().isBlank() ? null : request.contextId().trim();
        PeerReply reply = askPeer(id, request.message().trim(), ctx, Duration.ofSeconds(20));
        return new AskPeerResponse(
                id,
                sanitizeUntrustedReply(reply.text()),
                reply.contextId(),
                reply.state(),
                reply.protocolVersion(),
                reply.truncated(),
                true
        );
    }

    static String sanitizeUntrustedReply(String raw) {
        return PeerOutputSanitizer.sanitize(raw);
    }

    private PeerSnapshot loadSnapshot(UUID id, boolean requireEnabled) {
        PeerAgent peer = findOrThrow(id);
        if (requireEnabled && !peer.isEnabled()) {
            throw new BadRequestException("Peer agent '" + peer.getName() + "' is disabled.");
        }
        String decrypted = peer.getTokenCiphertext() == null
                ? null
                : cipher.decrypt(peer.getId(), originOf(peer.getBaseUrl()), peer.getTokenCiphertext());
        return new PeerSnapshot(
                peer.getId(),
                peer.getVersion(),
                peer.getBaseUrl(),
                peer.getTokenCiphertext(),
                decrypted,
                peer.getRpcUrl(),
                peer.getProtocolVersion(),
                peer.getStatus()
        );
    }

    private PeerAgentView applyRefreshResult(
            PeerSnapshot snapshot,
            PeerCard card,
            PeerCallException discoveryError
    ) {
        PeerAgent current = findOrThrow(snapshot.id());
        if (!Objects.equals(current.getVersion(), snapshot.version())
                || !Objects.equals(current.getBaseUrl(), snapshot.baseUrl())
                || !Objects.equals(current.getTokenCiphertext(), snapshot.tokenCiphertext())) {
            throw new ConflictException(
                    "Peer configuration changed while discovery was in progress; discarding stale card."
            );
        }

        Instant now = clock.instant();
        current.setLastSyncAttemptAt(now);
        if (discoveryError == null && card != null) {
            current.setCardJson(card.canonicalJson());
            current.setRpcUrl(card.rpcUrl());
            current.setProtocolVersion(card.protocolVersion());
            current.setStatus(PeerStatus.READY);
            current.setLastErrorCode(null);
            current.setLastSyncedAt(now);
        } else if (discoveryError != null) {
            // Preserve the last known-good cached card while recording the failure state.
            current.setStatus(PeerStatus.ERROR);
            current.setLastErrorCode(discoveryError.code().name());
        }
        return toView(repository.save(current));
    }

    private PeerAgent findOrThrow(UUID id) {
        if (id == null) {
            throw new BadRequestException("Peer ID is required.");
        }
        return repository.findById(id)
                .orElseThrow(() -> new NotFoundException("Peer agent not found: " + id));
    }

    private String validateNotSelf(String normalizedBaseUrl) {
        if (!selfPublicUrl.isEmpty() && normalizedBaseUrl.equalsIgnoreCase(selfPublicUrl)) {
            throw new BadRequestException("Cannot register this agent's own public URL as an external peer.");
        }
        return normalizedBaseUrl;
    }

    private static String normalizeName(String raw) {
        if (raw == null || raw.trim().isEmpty()) {
            throw new BadRequestException("Peer name is required.");
        }
        return raw.trim();
    }

    private static String originOf(String url) {
        URI uri = URI.create(url);
        String scheme = uri.getScheme().toLowerCase(Locale.ROOT);
        String host = uri.getHost().toLowerCase(Locale.ROOT);
        int port = uri.getPort();
        int defaultPort = "https".equals(scheme) ? 443 : 80;
        String suffix = (port == -1 || port == defaultPort) ? "" : ":" + port;
        return scheme + "://" + host + suffix;
    }

    private static String normalizeTagsToCsv(List<String> rawTags) {
        if (rawTags == null || rawTags.isEmpty()) {
            return null;
        }
        if (rawTags.size() > MAX_TAGS) {
            throw new BadRequestException("At most " + MAX_TAGS + " tags are allowed.");
        }
        Set<String> normalized = new LinkedHashSet<>();
        for (String raw : rawTags) {
            if (raw == null || raw.isBlank()) {
                throw new BadRequestException("Peer tags must not be blank.");
            }
            String slug = raw.trim().toLowerCase(Locale.ROOT);
            if (!TAG_SLUG.matcher(slug).matches()) {
                throw new BadRequestException(
                        "Invalid peer tag '" + raw.trim() + "'. Use 1-32 lowercase letters, digits, or hyphens."
                );
            }
            normalized.add(slug);
        }
        return String.join(",", normalized);
    }

    static List<String> parseTagsCsv(String csv) {
        if (csv == null || csv.isBlank()) {
            return List.of();
        }
        List<String> tags = new ArrayList<>();
        for (String part : csv.split(",")) {
            String trimmed = part.trim();
            if (!trimmed.isEmpty()) {
                tags.add(trimmed);
            }
        }
        return List.copyOf(tags);
    }

    private PeerAgentView toView(PeerAgent peer) {
        String cardName = null;
        String cardDescription = null;
        List<PeerSkillView> skills = List.of();
        if (peer.getCardJson() != null && !peer.getCardJson().isBlank()) {
            try {
                JsonNode root = json.readTree(peer.getCardJson());
                cardName = nonBlankOrNull(root.path("name").asString(""));
                cardDescription = nonBlankOrNull(root.path("description").asString(""));
                skills = parseSkillViews(root.path("skills"));
            } catch (JacksonException ignored) {
                skills = List.of();
            }
        }
        return new PeerAgentView(
                peer.getId(),
                peer.getVersion(),
                peer.getName(),
                peer.getBaseUrl(),
                peer.getRpcUrl(),
                peer.getProtocolVersion(),
                peer.getStatus(),
                peer.isEnabled(),
                peer.getTokenCiphertext() != null && !peer.getTokenCiphertext().isBlank(),
                peer.getLastErrorCode(),
                peer.getLastSyncAttemptAt(),
                peer.getLastSyncedAt(),
                cardName,
                cardDescription,
                skills,
                peer.getCategory().slug(),
                parseTagsCsv(peer.getTagsCsv())
        );
    }

    private static List<PeerSkillView> parseSkillViews(JsonNode skillsNode) {
        if (!skillsNode.isArray()) {
            return List.of();
        }
        List<PeerSkillView> views = new ArrayList<>();
        for (JsonNode item : skillsNode) {
            if (!item.isObject()) {
                continue;
            }
            String id = item.path("id").asString("").trim();
            String name = item.path("name").asString("").trim();
            String desc = item.path("description").asString("").trim();
            if (id.isEmpty() && name.isEmpty()) {
                continue;
            }
            List<String> tags = new ArrayList<>();
            if (item.path("tags").isArray()) {
                for (JsonNode t : item.path("tags")) {
                    String tag = t.asString("").trim();
                    if (!tag.isEmpty()) {
                        tags.add(tag);
                    }
                }
            }
            views.add(new PeerSkillView(
                    id.isEmpty() ? name : id,
                    name.isEmpty() ? id : name,
                    desc,
                    List.copyOf(tags)
            ));
        }
        return List.copyOf(views);
    }

    private static String nonBlankOrNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private record PeerSnapshot(
            UUID id,
            Long version,
            String baseUrl,
            String tokenCiphertext,
            String bearerToken,
            String rpcUrl,
            String protocolVersion,
            PeerStatus status
    ) {}
}
