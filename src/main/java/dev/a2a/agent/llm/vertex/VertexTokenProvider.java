package dev.a2a.agent.llm.vertex;

import dev.a2a.agent.llm.LlmException;
import dev.a2a.agent.llm.LlmException.Code;
import java.io.IOException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.PrivateKey;
import java.security.Signature;
import java.security.spec.PKCS8EncodedKeySpec;
import java.time.Clock;
import java.time.Instant;
import java.util.Base64;
import java.util.concurrent.locks.ReentrantLock;
import org.springframework.http.MediaType;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * Provides OAuth2 bearer tokens for Vertex AI either from an explicit static token
 * or by exchanging a signed RS256 JWT from a GCP service-account JSON file (zero external SDK deps).
 */
public class VertexTokenProvider {

    private static final String CLOUD_PLATFORM_SCOPE = "https://www.googleapis.com/auth/cloud-platform";
    private static final String DEFAULT_TOKEN_URI = "https://oauth2.googleapis.com/token";

    private final VertexGeminiProperties props;
    private final RestClient oauthClient;
    private final JsonMapper json;
    private final Clock clock;
    private final ReentrantLock lock = new ReentrantLock();

    private String cachedToken;
    private Instant expiresAt = Instant.EPOCH;

    public VertexTokenProvider(
            VertexGeminiProperties props,
            RestClient oauthClient,
            JsonMapper json,
            Clock clock
    ) {
        this.props = props;
        this.oauthClient = oauthClient;
        this.json = json;
        this.clock = clock;
    }

    public String getBearerToken() {
        if (!props.accessToken().isBlank()) {
            return props.accessToken();
        }
        lock.lock();
        try {
            Instant now = clock.instant();
            if (cachedToken != null && now.isBefore(expiresAt.minusSeconds(60))) {
                return cachedToken;
            }
            ServiceAccountCredentials sa = loadServiceAccount(Path.of(props.credentialsPath()));
            String assertion = buildSignedJwt(sa, now);
            String tokenUri = sa.tokenUri().isBlank() ? DEFAULT_TOKEN_URI : sa.tokenUri();
            String form = "grant_type=" + URLEncoder.encode(
                    "urn:ietf:params:oauth:grant-type:jwt-bearer", StandardCharsets.UTF_8)
                    + "&assertion=" + URLEncoder.encode(assertion, StandardCharsets.UTF_8);

            String raw = oauthClient.post()
                    .uri(tokenUri)
                    .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                    .body(form)
                    .retrieve()
                    .body(String.class);

            JsonNode root = json.readTree(raw);
            String token = root.path("access_token").asString("");
            long expiresIn = root.path("expires_in").asLong(3600);
            if (token.isBlank()) {
                throw new LlmException(Code.AUTH);
            }
            this.cachedToken = token;
            this.expiresAt = now.plusSeconds(Math.max(120, expiresIn));
            return token;
        } catch (RestClientException | JacksonException | IOException | GeneralSecurityException ex) {
            throw new LlmException(Code.AUTH);
        } finally {
            lock.unlock();
        }
    }

    private ServiceAccountCredentials loadServiceAccount(Path path) throws IOException {
        if (!Files.isRegularFile(path)) {
            throw new IOException("Credentials file not found");
        }
        JsonNode root = json.readTree(Files.readString(path, StandardCharsets.UTF_8));
        String clientEmail = root.path("client_email").asString("");
        String privateKeyPem = root.path("private_key").asString("");
        String tokenUri = root.path("token_uri").asString(DEFAULT_TOKEN_URI);
        if (clientEmail.isBlank() || privateKeyPem.isBlank()) {
            throw new IOException("Invalid service account JSON");
        }
        return new ServiceAccountCredentials(clientEmail, privateKeyPem, tokenUri);
    }

    private String buildSignedJwt(ServiceAccountCredentials sa, Instant now)
            throws GeneralSecurityException {
        Base64.Encoder urlEnc = Base64.getUrlEncoder().withoutPadding();
        String headerJson = "{\"alg\":\"RS256\",\"typ\":\"JWT\"}";

        ObjectNode claims = json.createObjectNode();
        claims.put("iss", sa.clientEmail());
        claims.put("scope", CLOUD_PLATFORM_SCOPE);
        claims.put("aud", sa.tokenUri().isBlank() ? DEFAULT_TOKEN_URI : sa.tokenUri());
        claims.put("iat", now.getEpochSecond());
        claims.put("exp", now.plusSeconds(3600).getEpochSecond());

        String signingInput = urlEnc.encodeToString(headerJson.getBytes(StandardCharsets.UTF_8))
                + "."
                + urlEnc.encodeToString(json.writeValueAsString(claims).getBytes(StandardCharsets.UTF_8));

        PrivateKey privateKey = parsePkcs8Pem(sa.privateKeyPem());
        Signature sig = Signature.getInstance("SHA256withRSA");
        sig.initSign(privateKey);
        sig.update(signingInput.getBytes(StandardCharsets.UTF_8));
        String signature = urlEnc.encodeToString(sig.sign());
        return signingInput + "." + signature;
    }

    private static PrivateKey parsePkcs8Pem(String pem) throws GeneralSecurityException {
        String stripped = pem
                .replace("-----BEGIN PRIVATE KEY-----", "")
                .replace("-----END PRIVATE KEY-----", "")
                .replaceAll("\\s+", "");
        byte[] der = Base64.getDecoder().decode(stripped);
        return KeyFactory.getInstance("RSA").generatePrivate(new PKCS8EncodedKeySpec(der));
    }

    private record ServiceAccountCredentials(String clientEmail, String privateKeyPem, String tokenUri) {}
}
