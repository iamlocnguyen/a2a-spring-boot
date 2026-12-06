package dev.a2a.common;

import java.text.Normalizer;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Set;

/**
 * Shared Vietnamese/English text normalizer (NFD combining mark stripping, đ -> d, lowercase)
 * and deterministic tokenizer used by both MemoryRetriever and PeerMatcher.
 */
public final class TextNormalizer {

    private TextNormalizer() {
    }

    public static String fold(String raw) {
        if (raw == null) {
            return "";
        }
        String trimmed = raw.trim();
        if (trimmed.isEmpty()) {
            return "";
        }
        String folded = trimmed.replace('đ', 'd').replace('Đ', 'D');
        String decomposed = Normalizer.normalize(folded, Normalizer.Form.NFD)
                .replaceAll("\\p{M}+", "");
        return decomposed.toLowerCase(Locale.ROOT).replaceAll("\\s+", " ").trim();
    }

    public static Set<String> tokenize(String raw) {
        return tokenizeCapped(raw, Integer.MAX_VALUE);
    }

    public static Set<String> tokenizeCapped(String raw, int maxDistinctTokens) {
        if (maxDistinctTokens <= 0) {
            return Set.of();
        }
        String normalized = fold(raw);
        if (normalized.isEmpty()) {
            return Set.of();
        }
        String[] parts = normalized.split("[^\\p{L}\\p{N}]+");
        Set<String> tokens = new LinkedHashSet<>();
        for (String part : parts) {
            if (part.length() >= 2) {
                tokens.add(part);
                if (tokens.size() >= maxDistinctTokens) {
                    break;
                }
            }
        }
        return tokens.isEmpty() ? Set.of() : Collections.unmodifiableSet(tokens);
    }
}
