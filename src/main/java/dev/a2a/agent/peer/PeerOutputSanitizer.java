package dev.a2a.agent.peer;

import dev.a2a.common.SensitiveContentScanner;

/**
 * Shared sanitizer for untrusted peer A2A responses and outbound collaboration summaries.
 * Strips control, bidi-override, and zero-width characters while keeping markup as inert text.
 */
public final class PeerOutputSanitizer {

    public static final int DEFAULT_MAX_CODE_POINTS = 8_000;

    private PeerOutputSanitizer() {
    }

    public static String sanitize(String raw) {
        return sanitize(raw, DEFAULT_MAX_CODE_POINTS);
    }

    public static String sanitize(String raw, int maxCodePoints) {
        if (raw == null || raw.isEmpty() || maxCodePoints <= 0) {
            return "";
        }
        StringBuilder out = new StringBuilder(Math.min(raw.length(), maxCodePoints));
        int[] count = {0};
        raw.codePoints().forEach(cp -> {
            if (count[0] >= maxCodePoints) {
                return;
            }
            boolean isAllowedWhitespace = cp == '\n' || cp == '\t';
            boolean isControl = Character.isISOControl(cp) && !isAllowedWhitespace;
            boolean isBidiOverride = (cp >= 0x202A && cp <= 0x202E) || (cp >= 0x2066 && cp <= 0x2069);
            boolean isZeroWidth = cp == 0x200B || cp == 0x200C || cp == 0x200D || cp == 0xFEFF;
            if (!isControl && !isBidiOverride && !isZeroWidth) {
                out.appendCodePoint(cp);
                count[0]++;
            }
        });
        return out.toString();
    }

    /**
     * Sanitizes untrusted text and replaces it with a safe placeholder if secret patterns are detected.
     */
    public static String sanitizeAndRedactSecrets(String raw, int maxCodePoints) {
        String sanitized = sanitize(raw, maxCodePoints);
        if (SensitiveContentScanner.containsSecret(sanitized)) {
            return "[REDACTED: potential sensitive content]";
        }
        return sanitized;
    }
}
