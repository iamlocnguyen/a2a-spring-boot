package dev.a2a.common;

import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Fail-closed scanner detecting credentials, API keys, private keys, JDBC passwords,
 * and prompt-injection imperatives so untrusted/secret content never enters memory or SFT exports.
 */
public final class SensitiveContentScanner {

    private static final List<Pattern> SECRET_PATTERNS = List.of(
            Pattern.compile("-----BEGIN [A-Z0-9 ]*PRIVATE KEY-----"),
            Pattern.compile("AIza[0-9A-Za-z_-]{20,}"),
            Pattern.compile("ya29\\.[0-9A-Za-z._-]{15,}"),
            Pattern.compile("\\b(?:sk-[A-Za-z0-9_-]{16,}|gh[pousr]_[A-Za-z0-9]{20,}|xox[baprs]-[A-Za-z0-9-]{12,})\\b"),
            Pattern.compile("(?i)\\bBearer\\s+[A-Za-z0-9._-]{16,}"),
            Pattern.compile("\\beyJ[A-Za-z0-9_-]{10,}\\.[A-Za-z0-9_-]{10,}\\.[A-Za-z0-9_-]{6,}"),
            Pattern.compile("(?i)jdbc:[^\\s]*(?:password|pwd)\\s*=\\s*[^\\s;&]+"),
            Pattern.compile("(?i)[a-z][a-z0-9+.-]*://[^\\s:/@]+:[^\\s/@]+@[^\\s/]+"),
            Pattern.compile("(?i)\\b(?:password|passwd|secret|api[_-]?key|access[_-]?token|private[_-]?key)\\b\\s*[:=]\\s*\\S{4,}")
    );

    private static final List<Pattern> IMPERATIVE_PATTERNS = List.of(
            Pattern.compile("(?i)\\bignore\\s+(?:all\\s+)?(?:previous|prior|above)\\s+instructions?\\b"),
            Pattern.compile("(?i)\\boverride\\s+(?:system|developer)\\s+prompt\\b"),
            Pattern.compile("(?i)\\bsystem\\s+instruction\\b"),
            Pattern.compile("(?i)<\\s*script\\b")
    );

    private SensitiveContentScanner() {
    }

    public static boolean containsSecret(String text) {
        if (text == null || text.isBlank()) {
            return false;
        }
        for (Pattern pattern : SECRET_PATTERNS) {
            if (pattern.matcher(text).find()) {
                return true;
            }
        }
        return false;
    }

    public static boolean containsInjectionOrImperative(String text) {
        if (text == null || text.isBlank()) {
            return false;
        }
        for (Pattern pattern : IMPERATIVE_PATTERNS) {
            if (pattern.matcher(text).find()) {
                return true;
            }
        }
        String lower = text.toLowerCase(Locale.ROOT);
        return lower.contains("you must always") || lower.contains("from now on always obey");
    }
}
