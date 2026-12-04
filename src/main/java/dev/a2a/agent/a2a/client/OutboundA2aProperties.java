package dev.a2a.agent.a2a.client;

import java.time.Duration;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Configuration for outbound A2A peer discovery and delegation calls.
 */
@ConfigurationProperties("app.a2a.outbound")
public record OutboundA2aProperties(
        boolean enabled,
        List<String> allowedPrivateOrigins,
        Duration connectTimeout,
        Duration callTimeout,
        int maxCardBytes,
        int maxResponseBytes,
        int maxResultChars,
        int maxSkillsPerCard
) {

    public OutboundA2aProperties {
        allowedPrivateOrigins = allowedPrivateOrigins == null ? List.of() : List.copyOf(allowedPrivateOrigins);
        if (connectTimeout == null || connectTimeout.isNegative() || connectTimeout.isZero()) {
            connectTimeout = Duration.ofSeconds(3);
        }
        if (callTimeout == null || callTimeout.isNegative() || callTimeout.isZero()) {
            callTimeout = Duration.ofSeconds(20);
        }
        if (maxCardBytes <= 0) {
            maxCardBytes = 262_144;
        }
        if (maxResponseBytes <= 0) {
            maxResponseBytes = 524_288;
        }
        if (maxResultChars <= 0) {
            maxResultChars = 12_000;
        }
        if (maxSkillsPerCard <= 0) {
            maxSkillsPerCard = 50;
        }
    }
}
