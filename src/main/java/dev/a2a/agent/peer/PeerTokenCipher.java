package dev.a2a.agent.peer;

import dev.a2a.common.BadRequestException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.UUID;
import javax.crypto.Cipher;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Encrypts and decrypts optional peer bearer tokens using AES-256-GCM bound to peer ID + origin AAD.
 * Never falls back to plaintext persistence when A2A_PEER_TOKEN_KEY is unset.
 */
@Component
public class PeerTokenCipher {

    private static final String PREFIX = "v1:";
    private static final int IV_BYTES = 12;
    private static final int TAG_BITS = 128;

    private final SecretKey key;
    private final SecureRandom random = new SecureRandom();

    public PeerTokenCipher(@Value("${app.a2a.outbound.peer-token-key:}") String rawBase64Key) {
        if (rawBase64Key == null || rawBase64Key.isBlank()) {
            this.key = null;
        } else {
            byte[] decoded;
            try {
                decoded = Base64.getDecoder().decode(rawBase64Key.trim());
            } catch (IllegalArgumentException ex) {
                throw new IllegalStateException("A2A_PEER_TOKEN_KEY must be valid Base64.", ex);
            }
            if (decoded.length != 32) {
                throw new IllegalStateException("A2A_PEER_TOKEN_KEY must decode to exactly 32 bytes (256-bit AES key).");
            }
            this.key = new SecretKeySpec(decoded, "AES");
        }
    }

    public boolean isConfigured() {
        return key != null;
    }

    public String encrypt(UUID peerId, String origin, String plaintext) {
        if (plaintext == null || plaintext.isBlank()) {
            return null;
        }
        if (key == null) {
            throw new BadRequestException(
                    "A2A_PEER_TOKEN_KEY is not configured on the server; cannot store peer bearer tokens."
            );
        }
        try {
            byte[] iv = new byte[IV_BYTES];
            random.nextBytes(iv);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, key, new GCMParameterSpec(TAG_BITS, iv));
            cipher.updateAAD(aadBytes(peerId, origin));
            byte[] encrypted = cipher.doFinal(plaintext.trim().getBytes(StandardCharsets.UTF_8));
            ByteBuffer combined = ByteBuffer.allocate(iv.length + encrypted.length);
            combined.put(iv);
            combined.put(encrypted);
            return PREFIX + Base64.getEncoder().encodeToString(combined.array());
        } catch (GeneralSecurityException ex) {
            throw new IllegalStateException("Failed to encrypt peer token.", ex);
        }
    }

    public String decrypt(UUID peerId, String origin, String ciphertext) {
        if (ciphertext == null || ciphertext.isBlank()) {
            return null;
        }
        if (key == null) {
            throw new IllegalStateException("A2A_PEER_TOKEN_KEY is missing; cannot decrypt stored peer token.");
        }
        if (!ciphertext.startsWith(PREFIX)) {
            throw new IllegalStateException("Unsupported peer token ciphertext format.");
        }
        try {
            byte[] combined = Base64.getDecoder().decode(ciphertext.substring(PREFIX.length()));
            if (combined.length <= IV_BYTES) {
                throw new IllegalStateException("Malformed peer token ciphertext.");
            }
            byte[] iv = new byte[IV_BYTES];
            byte[] encrypted = new byte[combined.length - IV_BYTES];
            System.arraycopy(combined, 0, iv, 0, IV_BYTES);
            System.arraycopy(combined, IV_BYTES, encrypted, 0, encrypted.length);

            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(TAG_BITS, iv));
            cipher.updateAAD(aadBytes(peerId, origin));
            byte[] plaintext = cipher.doFinal(encrypted);
            return new String(plaintext, StandardCharsets.UTF_8);
        } catch (GeneralSecurityException | IllegalArgumentException ex) {
            throw new IllegalStateException("Failed to decrypt peer token.", ex);
        }
    }

    private static byte[] aadBytes(UUID peerId, String origin) {
        return (peerId + "|" + origin).getBytes(StandardCharsets.UTF_8);
    }
}
