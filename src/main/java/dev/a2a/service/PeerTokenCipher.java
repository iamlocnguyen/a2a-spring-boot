package dev.a2a.service;

import dev.a2a.config.A2aOutboundProperties;
import dev.a2a.exception.ApiException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Base64;
import javax.crypto.Cipher;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.stereotype.Component;

/**
 * Encrypts and decrypts optional peer bearer tokens at rest using AES-256-GCM.
 *
 * <p>Ciphertext format: {@code v1:<base64(12-byte-iv || ciphertext || 16-byte-gcm-tag)>}.
 * The encryption key is only required when storing or reading a peer token; deployments with
 * unauthenticated peers can run without setting {@code A2A_PEER_TOKEN_KEY}.
 */
@Component
public class PeerTokenCipher {

    private static final String PREFIX = "v1:";
    private static final String TRANSFORMATION = "AES/GCM/NoPadding";
    private static final int KEY_BYTES = 32;
    private static final int IV_BYTES = 12;
    private static final int TAG_BITS = 128;

    private final SecretKey secretKey;
    private final SecureRandom random = new SecureRandom();

    /**
     * Parses the optional Base64-encoded 32-byte key from {@link A2aOutboundProperties}.
     *
     * @param props Outbound properties containing {@code tokenEncryptionKey}.
     * @throws IllegalStateException if a non-blank key is provided but is not valid Base64 of 32 bytes.
     */
    public PeerTokenCipher(A2aOutboundProperties props) {
        String rawKey = props.tokenEncryptionKey();
        if (rawKey == null || rawKey.isBlank()) {
            this.secretKey = null;
        } else {
            byte[] decoded;
            try {
                decoded = Base64.getDecoder().decode(rawKey.strip());
            } catch (IllegalArgumentException ex) {
                throw new IllegalStateException(
                        "Invalid A2A_PEER_TOKEN_KEY: must be a Base64-encoded 32-byte AES-256 key.", ex);
            }
            if (decoded.length != KEY_BYTES) {
                throw new IllegalStateException(
                        "Invalid A2A_PEER_TOKEN_KEY: decoded key must be exactly 32 bytes (256 bits).");
            }
            this.secretKey = new SecretKeySpec(decoded, "AES");
        }
    }

    /**
     * Returns whether an AES-256 encryption key is configured.
     */
    public boolean isConfigured() {
        return secretKey != null;
    }

    /**
     * Encrypts a plaintext bearer token into {@code v1:...} format using a fresh random 12-byte IV.
     *
     * @param plaintext Non-blank token to encrypt.
     * @return Encrypted ciphertext string, or {@code null} if {@code plaintext} is null/blank.
     * @throws ApiException {@code 400 Bad Request} if no encryption key is configured.
     */
    public String encrypt(String plaintext) {
        if (plaintext == null || plaintext.isBlank()) {
            return null;
        }
        SecretKey key = requireKey();
        try {
            byte[] iv = new byte[IV_BYTES];
            random.nextBytes(iv);
            Cipher cipher = Cipher.getInstance(TRANSFORMATION);
            cipher.init(Cipher.ENCRYPT_MODE, key, new GCMParameterSpec(TAG_BITS, iv));
            byte[] ct = cipher.doFinal(plaintext.strip().getBytes(StandardCharsets.UTF_8));
            ByteBuffer combined = ByteBuffer.allocate(iv.length + ct.length);
            combined.put(iv);
            combined.put(ct);
            return PREFIX + Base64.getEncoder().encodeToString(combined.array());
        } catch (GeneralSecurityException ex) {
            throw new IllegalStateException("Failed to encrypt peer auth token.", ex);
        }
    }

    /**
     * Decrypts a stored {@code v1:...} ciphertext back to the plaintext bearer token.
     *
     * @param stored Encrypted ciphertext stored on {@code PeerAgent}.
     * @return Plaintext bearer token, or {@code null} if {@code stored} is null/blank.
     * @throws ApiException if the key is missing or decryption fails.
     */
    public String decrypt(String stored) {
        if (stored == null || stored.isBlank()) {
            return null;
        }
        SecretKey key = requireKey();
        if (!stored.startsWith(PREFIX)) {
            throw new IllegalStateException("Unsupported peer token ciphertext format.");
        }
        try {
            byte[] combined = Base64.getDecoder().decode(stored.substring(PREFIX.length()));
            if (combined.length <= IV_BYTES) {
                throw new IllegalStateException("Corrupted peer token ciphertext.");
            }
            byte[] iv = new byte[IV_BYTES];
            byte[] ct = new byte[combined.length - IV_BYTES];
            System.arraycopy(combined, 0, iv, 0, IV_BYTES);
            System.arraycopy(combined, IV_BYTES, ct, 0, ct.length);
            Cipher cipher = Cipher.getInstance(TRANSFORMATION);
            cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(TAG_BITS, iv));
            return new String(cipher.doFinal(ct), StandardCharsets.UTF_8);
        } catch (IllegalArgumentException | GeneralSecurityException ex) {
            throw new IllegalStateException("Failed to decrypt peer auth token — check A2A_PEER_TOKEN_KEY.", ex);
        }
    }

    private SecretKey requireKey() {
        if (secretKey == null) {
            throw ApiException.badRequest(
                    "Peer authToken requires A2A_PEER_TOKEN_KEY (Base64-encoded 32-byte key) to be configured.");
        }
        return secretKey;
    }
}
