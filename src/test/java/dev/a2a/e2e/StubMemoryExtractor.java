package dev.a2a.e2e;

import dev.a2a.agent.memory.MemoryExtractor;
import dev.a2a.common.SensitiveContentScanner;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.context.annotation.Primary;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/**
 * Deterministic rule-based MemoryExtractor active ONLY under @Profile("e2e").
 */
@Component
@Primary
@Profile("e2e")
public class StubMemoryExtractor implements MemoryExtractor {

    private static final Pattern PREF_PATTERN = Pattern.compile(
            "(?i)(?:i prefer|i use|my name is|tôi thích|tôi dùng)\\s+([^.,;\\n]{2,120})"
    );

    @Override
    public List<MemoryCandidate> extract(String userMessage) {
        if (userMessage == null || userMessage.isBlank()) {
            return List.of();
        }
        if (SensitiveContentScanner.containsSecret(userMessage)
                || SensitiveContentScanner.containsInjectionOrImperative(userMessage)) {
            return List.of();
        }

        Matcher matcher = PREF_PATTERN.matcher(userMessage);
        List<MemoryCandidate> found = new ArrayList<>();
        int index = 0;
        while (matcher.find() && found.size() < 3) {
            String fullMatch = matcher.group(0).trim();
            String tail = matcher.group(1).trim();
            if (SensitiveContentScanner.containsSecret(fullMatch)
                    || SensitiveContentScanner.containsInjectionOrImperative(fullMatch)) {
                continue;
            }
            String key = "e2e:" + Integer.toUnsignedString(tail.toLowerCase().hashCode(), 36) + "-" + index++;
            found.add(new MemoryCandidate("preference", key, "User stated: " + fullMatch, fullMatch));
        }
        return List.copyOf(found);
    }
}
