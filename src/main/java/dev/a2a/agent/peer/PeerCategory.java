package dev.a2a.agent.peer;

import dev.a2a.common.BadRequestException;
import java.util.Locale;

/**
 * Closed domain category enum for locally curated A2A peer agents.
 * Always local metadata — never overwritten by untrusted remote Agent Cards.
 */
public enum PeerCategory {
    GENERAL,
    LEARNING,
    DEVELOPER_TOOLS,
    RESEARCH,
    PRODUCTIVITY,
    DIRECTORY,
    OTHER;

    public String slug() {
        return name().toLowerCase(Locale.ROOT).replace('_', '-');
    }

    public static PeerCategory parseOptional(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String normalized = raw.trim().toUpperCase(Locale.ROOT).replace('-', '_');
        try {
            return PeerCategory.valueOf(normalized);
        } catch (IllegalArgumentException ex) {
            throw new BadRequestException(
                    "Invalid peer category '" + raw.trim() + "'. Allowed: general, learning, developer-tools, research, productivity, directory, other."
            );
        }
    }

    public static PeerCategory parseOrDefault(String raw, PeerCategory defaultCategory) {
        PeerCategory parsed = parseOptional(raw);
        return parsed != null ? parsed : defaultCategory;
    }
}
