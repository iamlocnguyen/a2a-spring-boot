package dev.a2a.agent.a2a.client;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.a2a.agent.a2a.client.PeerCallException.Code;
import java.net.InetAddress;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Test;

class PeerUrlPolicyTest {

    private static OutboundA2aProperties props(List<String> allowlist) {
        return new OutboundA2aProperties(
                true, allowlist, Duration.ofSeconds(3), Duration.ofSeconds(10), 262144, 524288, 12000, 50
        );
    }

    private PeerUrlPolicy publicPolicy(String resolvedIp) {
        return new PeerUrlPolicy(props(List.of()), host -> new InetAddress[]{InetAddress.getByName(resolvedIp)});
    }

    @Test
    void normalizeAndValidateBaseUrl_acceptsPublicHttpsAndStripsTrailingSlash() {
        PeerUrlPolicy policy = publicPolicy("93.184.216.34");
        assertThat(policy.normalizeAndValidateBaseUrl("https://Agent.Example.com/team/"))
                .isEqualTo("https://agent.example.com/team");
        assertThat(policy.joinPath("https://agent.example.com/team", "/.well-known/agent-card.json"))
                .isEqualTo("https://agent.example.com/team/.well-known/agent-card.json");
    }

    @Test
    void normalizeAndValidateBaseUrl_rejectsInvalidSyntaxSchemesAndSsrfTargets() {
        PeerUrlPolicy policy = publicPolicy("93.184.216.34");

        for (String bad : List.of(
                "",
                "   ",
                "file:///etc/passwd",
                "javascript:alert(1)",
                "http://agent.example.com",
                "https://user:pass@agent.example.com",
                "https://agent.example.com?q=1",
                "https://agent.example.com#frag",
                "https://agent.example.com/a/../b"
        )) {
            assertThatThrownBy(() -> policy.normalizeAndValidateBaseUrl(bad))
                    .isInstanceOf(PeerCallException.class)
                    .extracting(e -> ((PeerCallException) e).code())
                    .isEqualTo(Code.URL_BLOCKED);
        }

        for (String internalIp : List.of(
                "127.0.0.1",
                "::1",
                "10.0.0.5",
                "172.16.0.1",
                "192.168.1.10",
                "169.254.169.254",
                "100.64.0.1",
                "0.0.0.0"
        )) {
            PeerUrlPolicy ssrfPolicy = publicPolicy(internalIp);
            assertThatThrownBy(() -> ssrfPolicy.normalizeAndValidateBaseUrl("https://evil.example.com"))
                    .isInstanceOf(PeerCallException.class)
                    .extracting(e -> ((PeerCallException) e).code())
                    .isEqualTo(Code.URL_BLOCKED);
        }
    }

    @Test
    void allowlist_allowsExactLocalOriginAndRejectsWrongPortOrMetadata() {
        PeerUrlPolicy policy = new PeerUrlPolicy(
                props(List.of("http://localhost:9001", "http://169.254.169.254")),
                host -> switch (host.toLowerCase()) {
                    case "localhost" -> new InetAddress[]{InetAddress.getByName("127.0.0.1")};
                    default -> new InetAddress[]{InetAddress.getByName("169.254.169.254")};
                }
        );

        assertThat(policy.normalizeAndValidateBaseUrl("http://localhost:9001/"))
                .isEqualTo("http://localhost:9001");

        assertThatThrownBy(() -> policy.normalizeAndValidateBaseUrl("http://localhost:9002"))
                .isInstanceOf(PeerCallException.class)
                .extracting(e -> ((PeerCallException) e).code())
                .isEqualTo(Code.URL_BLOCKED);

        // Link-local / metadata IP is blocked even if explicitly listed in allowlist.
        assertThatThrownBy(() -> policy.normalizeAndValidateBaseUrl("http://169.254.169.254"))
                .isInstanceOf(PeerCallException.class)
                .extracting(e -> ((PeerCallException) e).code())
                .isEqualTo(Code.URL_BLOCKED);
    }

    @Test
    void validateSameOriginEndpoint_enforcesExactSchemeHostAndPort() {
        PeerUrlPolicy policy = publicPolicy("93.184.216.34");
        assertThat(policy.validateSameOriginEndpoint("https://agent.example.com", "https://agent.example.com:443/a2a"))
                .isEqualTo("https://agent.example.com/a2a");

        for (String crossOrigin : List.of(
                "http://agent.example.com/a2a",
                "https://other.example.com/a2a",
                "https://agent.example.com:8443/a2a"
        )) {
            assertThatThrownBy(() -> policy.validateSameOriginEndpoint("https://agent.example.com", crossOrigin))
                    .isInstanceOf(PeerCallException.class)
                    .extracting(e -> ((PeerCallException) e).code())
                    .isEqualTo(Code.URL_BLOCKED);
        }
    }
}
