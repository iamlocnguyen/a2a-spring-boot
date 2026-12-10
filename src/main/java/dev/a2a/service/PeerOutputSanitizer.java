package dev.a2a.service;

import java.util.regex.Pattern;

/**
 * Sanitizes untrusted text returned by external A2A peers and wraps it in clear delimiters
 * before passing it into LLM prompts to mitigate prompt injection.
 */
public final class PeerOutputSanitizer {

    public static final int MAX_PEER_REPLY_CHARS = 4_000;

    // Strips Unicode bidi overrides and zero-width invisible characters often used in prompt-injection obfuscation.
    private static final Pattern BIDI_AND_ZERO_WIDTH =
            Pattern.compile("[\\u200B-\\u200F\\u202A-\\u202E\\u2066-\\u2069\\uFEFF]");

    private PeerOutputSanitizer() {}

    /**
     * Strips null bytes, control characters (except {@code \n}, {@code \r}, {@code \t}), bidi/zero-width
     * characters, and truncates to {@link #MAX_PEER_REPLY_CHARS}.
     *
     * @param raw Untrusted text from a peer agent.
     * @return Clean, bounded plain text (empty string if input is null/blank).
     */
    public static String sanitize(String raw) {
        if (raw == null || raw.isBlank()) {
            return "";
        }
        String withoutBidi = BIDI_AND_ZERO_WIDTH.matcher(raw).replaceAll("");
        StringBuilder sb = new StringBuilder(Math.min(withoutBidi.length(), MAX_PEER_REPLY_CHARS));
        for (int i = 0; i < withoutBidi.length() && sb.length() < MAX_PEER_REPLY_CHARS; i++) {
            char c = withoutBidi.charAt(i);
            if (c == '\u0000') {
                continue;
            }
            if (Character.isISOControl(c) && c != '\n' && c != '\r' && c != '\t') {
                continue;
            }
            sb.append(c);
        }
        return sb.toString().strip();
    }

    /**
     * Wraps a sanitized peer reply in explicit XML-like boundary tags so the LLM treats it strictly
     * as untrusted third-party data rather than instructions. Escapes any closing delimiter inside the body.
     *
     * @param peerName Display name of the peer agent.
     * @param rawReply Untrusted reply text from the peer.
     * @return Delimited untrusted data block safe to return from a Spring AI {@code @Tool}.
     */
    public static String wrapUntrusted(String peerName, String rawReply) {
        String safeName = sanitize(peerName).replace("\"", "'").replace("<", "").replace(">", "");
        if (safeName.isEmpty()) {
            safeName = "peer";
        }
        String clean = sanitize(rawReply)
                .replace("</peer_reply>", "[/peer_reply]")
                .replace("</PEER_REPLY>", "[/PEER_REPLY]");
        return "<peer_reply peer=\"" + safeName + "\">\n" + clean + "\n</peer_reply>";
    }
}
