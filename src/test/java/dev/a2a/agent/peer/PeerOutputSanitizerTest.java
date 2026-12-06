package dev.a2a.agent.peer;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class PeerOutputSanitizerTest {

    @Test
    void stripsBidiControlAndZeroWidthButPreservesMarkupAsPlainText() {
        String raw = "ok\u202E\u0007\u200B<script>alert(1)</script>\n\tHello";
        String sanitized = PeerOutputSanitizer.sanitize(raw);
        assertThat(sanitized).isEqualTo("ok<script>alert(1)</script>\n\tHello");
    }

    @Test
    void clampsByCodePointWithoutSplittingSurrogatePairs() {
        String emoji = "\uD83D\uDE80"; // rocket (2 UTF-16 chars, 1 code point)
        String raw = emoji.repeat(5);
        assertThat(PeerOutputSanitizer.sanitize(raw, 3)).isEqualTo(emoji.repeat(3));
        assertThat(PeerOutputSanitizer.sanitize(null)).isEmpty();
        assertThat(PeerOutputSanitizer.sanitize("abc", 0)).isEmpty();
    }

    @Test
    void redactsDetectedSecretsInPeerOutput() {
        String raw = "Here is token sk-1234567890abcdef123456 from peer";
        String redacted = PeerOutputSanitizer.sanitizeAndRedactSecrets(raw, 500);
        assertThat(redacted).isEqualTo("[REDACTED: potential sensitive content]");
        assertThat(redacted).doesNotContain("sk-1234567890");
    }
}
