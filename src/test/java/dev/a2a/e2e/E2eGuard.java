package dev.a2a.e2e;

import jakarta.annotation.PostConstruct;
import java.net.InetAddress;
import java.net.UnknownHostException;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

/**
 * Fail-fast safety guard ensuring @Profile("e2e") stubs only activate on loopback against test/e2e DBs.
 */
@Component
@org.springframework.context.annotation.Profile("e2e")
public class E2eGuard {

    private final Environment env;

    public E2eGuard(Environment env) {
        this.env = env;
    }

    @PostConstruct
    void verifySafeE2eEnvironment() {
        String address = env.getProperty("server.address", "127.0.0.1");
        try {
            if (!InetAddress.getByName(address).isLoopbackAddress()) {
                throw new IllegalStateException("E2E profile refuses non-loopback server.address: " + address);
            }
        } catch (UnknownHostException ex) {
            throw new IllegalStateException("Invalid server.address in E2E profile: " + address, ex);
        }

        String dbUrl = env.getProperty("spring.datasource.url", "");
        if (!dbUrl.contains("a2a_test") && !dbUrl.contains("a2a_e2e")) {
            throw new IllegalStateException("E2E profile refuses to run against non-test DB URL: " + dbUrl);
        }
    }
}
