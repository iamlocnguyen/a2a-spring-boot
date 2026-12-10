package dev.a2a.service;

import dev.a2a.config.A2aOutboundProperties;
import dev.a2a.dto.CreatePeerRequest;
import dev.a2a.dto.PeerAgentResponse;
import dev.a2a.dto.PeerAskResponse;
import dev.a2a.dto.PeerCard;
import dev.a2a.dto.PeerReply;
import dev.a2a.dto.PeerSkillDto;
import dev.a2a.dto.UpdatePeerRequest;
import dev.a2a.entity.PeerAgent;
import dev.a2a.entity.PeerProtocolVersion;
import dev.a2a.entity.PeerStatus;
import dev.a2a.exception.ApiException;
import dev.a2a.exception.PeerCallException;
import dev.a2a.exception.PeerCallException.Code;
import dev.a2a.repository.PeerAgentRepository;
import dev.a2a.service.OutboundA2aClient.PeerTarget;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.core.JacksonException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/**
 * Business service managing external A2A peer registrations, Agent Card discovery, and outbound calls.
 *
 * <p>Uses short {@link TransactionTemplate} transactions for database reads/writes and executes all
 * outbound HTTP I/O strictly outside transactions so HikariCP connections are never held during remote calls.
 */
@Service
public class PeerAgentService {

    private static final Logger log = LoggerFactory.getLogger(PeerAgentService.class);
    private static final TypeReference<List<PeerSkillDto>> SKILL_LIST_TYPE = new TypeReference<>() {};

    private final TransactionTemplate tx;
    private final PeerAgentRepository repository;
    private final PeerUrlPolicy urlPolicy;
    private final PeerTokenCipher tokenCipher;
    private final OutboundA2aClient outboundClient;
    private final A2aOutboundProperties props;
    private final JsonMapper jsonMapper;

    public PeerAgentService(
            TransactionTemplate tx,
            PeerAgentRepository repository,
            PeerUrlPolicy urlPolicy,
            PeerTokenCipher tokenCipher,
            OutboundA2aClient outboundClient,
            A2aOutboundProperties props) {
        this.tx = tx;
        this.repository = repository;
        this.urlPolicy = urlPolicy;
        this.tokenCipher = tokenCipher;
        this.outboundClient = outboundClient;
        this.props = props;
        this.jsonMapper = JsonMapper.builder().build();
    }

    /**
     * Lists all registered peer agents ordered by most recently updated first.
     */
    public List<PeerAgentResponse> listPeers() {
        return tx.execute(status -> repository.findAllByOrderByUpdatedAtDescIdDesc().stream()
                .map(this::toResponse)
                .toList());
    }

    /**
     * Lists only enabled peer agents ordered by name (used by {@link PeerA2aTools}).
     */
    public List<PeerAgentResponse> listEnabledPeers() {
        return tx.execute(status -> repository.findByEnabledTrueOrderByNameAscIdAsc().stream()
                .map(this::toResponse)
                .toList());
    }

    /**
     * Returns a single peer agent by UUID, or throws {@code 404 Not Found}.
     */
    public PeerAgentResponse getPeer(UUID id) {
        return tx.execute(status -> toResponse(requirePeer(id)));
    }

    /**
     * Registers a new external A2A peer agent after normalizing and SSRF-validating its base URL.
     *
     * @param request Registration payload.
     * @return Saved peer view (token never exposed).
     * @throws ApiException {@code 400} on invalid/blocked URL or missing encryption key, {@code 409} on duplicate URL or max-peers limit.
     */
    public PeerAgentResponse createPeer(CreatePeerRequest request) {
        String normalizedBaseUrl = validateBaseUrlOrThrowApi(request.baseUrl());
        rejectNullBytes(request.name(), "name");
        rejectNullBytes(request.authToken(), "authToken");

        String name = (request.name() == null || request.name().isBlank())
                ? urlPolicy.extractHostName(normalizedBaseUrl)
                : request.name().strip();
        String encryptedToken = tokenCipher.encrypt(request.authToken());
        boolean enabled = request.enabled() == null || request.enabled();

        return tx.execute(status -> {
            if (repository.count() >= props.maxPeers()) {
                throw ApiException.conflict("Maximum number of registered peer agents (" + props.maxPeers() + ") reached.");
            }
            if (repository.existsByBaseUrl(normalizedBaseUrl)) {
                throw ApiException.conflict("A peer agent with this baseUrl is already registered.");
            }
            PeerAgent saved = repository.saveAndFlush(new PeerAgent(
                    name, normalizedBaseUrl, request.protocolVersion(), encryptedToken, enabled, now()));
            return toResponse(saved);
        });
    }

    /**
     * Partially updates a registered peer agent.
     *
     * <p>For {@code authToken}: {@code null} leaves it unchanged, {@code ""} clears it, and a non-blank
     * value encrypts and replaces it.
     */
    public PeerAgentResponse updatePeer(UUID id, UpdatePeerRequest request) {
        rejectNullBytes(request.name(), "name");
        rejectNullBytes(request.authToken(), "authToken");

        String normalizedNewUrl = request.baseUrl() == null
                ? null
                : validateBaseUrlOrThrowApi(request.baseUrl());
        String encryptedNewToken = (request.authToken() != null && !request.authToken().isBlank())
                ? tokenCipher.encrypt(request.authToken())
                : null;

        return tx.execute(status -> {
            PeerAgent peer = requirePeer(id);
            Instant now = now();

            if (request.name() != null) {
                String trimmed = request.name().strip();
                if (trimmed.isEmpty()) {
                    throw ApiException.badRequest("name must not be blank.");
                }
                peer.updateName(trimmed, now);
            }
            if (normalizedNewUrl != null && !normalizedNewUrl.equals(peer.getBaseUrl())) {
                if (repository.existsByBaseUrlAndIdNot(normalizedNewUrl, id)) {
                    throw ApiException.conflict("A peer agent with this baseUrl is already registered.");
                }
                peer.updateBaseUrl(normalizedNewUrl, now);
            }
            if (request.protocolVersion() != null) {
                peer.updateProtocolVersion(request.protocolVersion(), now);
            }
            if (request.authToken() != null) {
                peer.updateAuthTokenEnc(request.authToken().isBlank() ? null : encryptedNewToken, now);
            }
            if (request.enabled() != null) {
                peer.updateEnabled(request.enabled(), now);
            }
            return toResponse(repository.saveAndFlush(peer));
        });
    }

    /**
     * Deletes a registered peer agent by UUID, or throws {@code 404 Not Found}.
     */
    public void deletePeer(UUID id) {
        tx.executeWithoutResult(status -> {
            PeerAgent peer = requirePeer(id);
            repository.delete(peer);
        });
    }

    /**
     * Fetches the peer's Agent Card over HTTP (outside any DB transaction) and persists discovered
     * skills, protocol version, and RPC endpoint.
     */
    public PeerAgentResponse discoverPeer(UUID id) {
        PeerSnapshot snapshot = tx.execute(status -> snapshotOf(requirePeer(id)));
        PeerCard card;
        try {
            card = outboundClient.discover(snapshot.baseUrl(), snapshot.bearerToken());
        } catch (PeerCallException ex) {
            recordPeerError(id, ex.getCode().wireCode());
            throw mapPeerExceptionToApi(ex);
        }

        if (card.unsupportedAuthScheme() != null) {
            recordPeerError(id, Code.UNSUPPORTED_AUTH.wireCode());
            throw ApiException.badGateway(
                    "Peer requires an unsupported authentication scheme (" + card.unsupportedAuthScheme() + ").");
        }

        String serializedSkills = serializeSkills(card.skills());
        return tx.execute(status -> {
            PeerAgent peer = requirePeer(id);
            peer.recordDiscoverySuccess(
                    card.name(),
                    card.description(),
                    card.rpcUrl(),
                    card.detectedProtocol(),
                    serializedSkills,
                    now());
            return toResponse(repository.saveAndFlush(peer));
        });
    }

    /**
     * Sends a message to an enabled peer for REST API callers, mapping {@link PeerCallException}
     * to safe RFC 9457 {@link ApiException} statuses.
     */
    public PeerAskResponse askPeer(UUID id, String rawMessage, String contextId) {
        try {
            return askPeerInternal(id, rawMessage, contextId);
        } catch (PeerCallException ex) {
            throw mapPeerExceptionToApi(ex);
        }
    }

    /**
     * Sends a message to an enabled peer for Spring AI {@link PeerA2aTools}, letting the tool layer
     * translate {@link PeerCallException} directly into short {@code PEER_ERROR: <code>} strings.
     */
    PeerAskResponse askPeerForTool(UUID id, String rawMessage) {
        return askPeerInternal(id, rawMessage, null);
    }

    private PeerAskResponse askPeerInternal(UUID id, String rawMessage, String contextId) {
        rejectNullBytes(rawMessage, "message");
        rejectNullBytes(contextId, "contextId");
        String message = rawMessage == null ? "" : rawMessage.strip();
        if (message.isEmpty()) {
            throw ApiException.badRequest("message must not be blank.");
        }
        if (message.length() > 4_000) {
            throw ApiException.badRequest("message must not exceed 4000 characters.");
        }

        PeerSnapshot snapshot = tx.execute(status -> {
            PeerAgent peer = requirePeer(id);
            if (!peer.isEnabled()) {
                throw ApiException.conflict("Peer agent is currently disabled.");
            }
            return snapshotOf(peer);
        });

        PeerTarget target = new PeerTarget(
                snapshot.baseUrl(),
                snapshot.rpcUrl(),
                snapshot.effectiveProtocol(),
                snapshot.bearerToken());

        PeerReply reply;
        try {
            reply = outboundClient.sendMessage(target, message, contextId);
        } catch (PeerCallException ex) {
            recordPeerError(id, ex.getCode().wireCode());
            throw ex;
        }

        tx.executeWithoutResult(status -> repository.updateCallStatus(id, PeerStatus.READY, null, now()));

        String sanitizedText = PeerOutputSanitizer.sanitize(reply.text());
        return new PeerAskResponse(
                id, snapshot.name(), reply.taskId(), reply.contextId(), reply.state(), sanitizedText);
    }

    private void recordPeerError(UUID id, String wireCode) {
        try {
            tx.executeWithoutResult(status -> repository.updateCallStatus(id, PeerStatus.ERROR, wireCode, now()));
        } catch (RuntimeException ex) {
            log.warn("Failed to persist lastError={} for peer {}", wireCode, id, ex);
        }
    }

    private PeerSnapshot snapshotOf(PeerAgent peer) {
        String token = tokenCipher.decrypt(peer.getAuthTokenEnc());
        return new PeerSnapshot(
                peer.getName(),
                peer.getBaseUrl(),
                peer.getRpcUrl(),
                peer.resolveEffectiveProtocol(),
                token);
    }

    private PeerAgent requirePeer(UUID id) {
        return repository.findById(id).orElseThrow(() -> ApiException.notFound("Peer agent not found."));
    }

    private String validateBaseUrlOrThrowApi(String rawUrl) {
        try {
            return urlPolicy.normalizeAndValidateBaseUrl(rawUrl);
        } catch (PeerCallException ex) {
            throw ApiException.badRequest(ex.getMessage());
        }
    }

    private static void rejectNullBytes(String value, String fieldName) {
        if (value != null && value.indexOf('\u0000') >= 0) {
            throw ApiException.badRequest("Field '" + fieldName + "' contains invalid control characters.");
        }
    }

    private static ApiException mapPeerExceptionToApi(PeerCallException ex) {
        return switch (ex.getCode()) {
            case INVALID_URL, BLOCKED_HOST -> ApiException.badRequest(ex.getMessage());
            case TIMEOUT -> ApiException.gatewayTimeout("Peer agent timed out.");
            case REDIRECT_BLOCKED,
                    UNREACHABLE,
                    TOO_LARGE,
                    UNSUPPORTED_STREAMING,
                    UNSUPPORTED_AUTH,
                    HTTP_ERROR,
                    PROTOCOL_ERROR,
                    REMOTE_ERROR,
                    TASK_INCOMPLETE,
                    EMPTY_REPLY -> ApiException.badGateway("Peer agent call failed (" + ex.getCode().wireCode() + ").");
        };
    }

    private PeerAgentResponse toResponse(PeerAgent peer) {
        return PeerAgentResponse.from(peer, deserializeSkills(peer.getSkillsJson()));
    }

    private String serializeSkills(List<PeerSkillDto> skills) {
        if (skills == null || skills.isEmpty()) {
            return "[]";
        }
        try {
            return jsonMapper.writeValueAsString(skills);
        } catch (JacksonException ex) {
            log.warn("Failed to serialize peer skills", ex);
            return "[]";
        }
    }

    private List<PeerSkillDto> deserializeSkills(String json) {
        if (json == null || json.isBlank()) {
            return List.of();
        }
        try {
            return jsonMapper.readValue(json, SKILL_LIST_TYPE);
        } catch (JacksonException ex) {
            log.warn("Failed to deserialize peer skills", ex);
            return List.of();
        }
    }

    private static Instant now() {
        return Instant.now().truncatedTo(ChronoUnit.MICROS);
    }

    private record PeerSnapshot(
            String name,
            String baseUrl,
            String rpcUrl,
            PeerProtocolVersion effectiveProtocol,
            String bearerToken) {}
}
