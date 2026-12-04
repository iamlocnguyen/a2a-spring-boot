package dev.a2a.agent.peer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.a2a.common.BadRequestException;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class PeerTokenCipherTest {

    private static final String TEST_KEY = Base64.getEncoder()
            .encodeToString("0123456789abcdef0123456789abcdef".getBytes(StandardCharsets.UTF_8));

    @Test
    void encryptAndDecrypt_roundTripsWithMatchingPeerAndOrigin() {
        PeerTokenCipher cipher = new PeerTokenCipher(TEST_KEY);
        UUID peerId = UUID.randomUUID();
        String origin = "https://peer.example.com";

        String encrypted = cipher.encrypt(peerId, origin, "secret-token-123");
        assertThat(encrypted).startsWith("v1:").doesNotContain("secret-token-123");
        assertThat(cipher.decrypt(peerId, origin, encrypted)).isEqualTo("secret-token-123");

        // AAD mismatch rejects tampering / cross-peer or cross-origin reuse.
        assertThatThrownBy(() -> cipher.decrypt(UUID.randomUUID(), origin, encrypted))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> cipher.decrypt(peerId, "https://other.example.com", encrypted))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void encrypt_rejectsTokenWhenKeyMissingWithoutPlaintextFallback() {
        PeerTokenCipher unconfigured = new PeerTokenCipher("");
        assertThat(unconfigured.isConfigured()).isFalse();
        assertThatThrownBy(() -> unconfigured.encrypt(UUID.randomUUID(), "https://peer.example.com", "secret"))
                .isInstanceOf(BadRequestException.class);
    }

    @Test
    void constructor_rejectsInvalidKeyLengthOrBase64() {
        assertThatThrownBy(() -> new PeerTokenCipher("not-base64!"))
                .isInstanceOf(IllegalStateException.class);
        String shortKey = Base64.getEncoder().encodeToString("short".getBytes(StandardCharsets.UTF_8));
        assertThatThrownBy(() -> new PeerTokenCipher(shortKey))
                .isInstanceOf(IllegalStateException.class);
    }
}
