package dev.a2a.e2e;

import dev.a2a.A2aApplication;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;

/**
 * Test-classpath entrypoint for running the live E2E server + local DemoPeerServer via:
 * ./mvnw.cmd spring-boot:test-run -Dspring-boot.run.profiles=e2e
 */
public final class E2eApplication {

    public static final int DEMO_PEER_PORT = 54390;

    private E2eApplication() {
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class E2eDemoPeerConfig {
        @Bean(destroyMethod = "close")
        DemoPeerServer demoPeerServer() {
            return DemoPeerServer.start(DEMO_PEER_PORT, "");
        }
    }

    public static void main(String[] args) {
        SpringApplication.from(A2aApplication::main)
                .with(E2eDemoPeerConfig.class)
                .run(args);
    }
}
