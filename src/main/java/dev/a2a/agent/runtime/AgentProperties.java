package dev.a2a.agent.runtime;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.ConstructorBinding;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import java.time.Clock;

/**
 * Core configuration for the Personal Agent runtime loop and identity.
 */
@ConfigurationProperties("app.agent")
public record AgentProperties(
        String name,
        String description,
        int maxSteps,
        int maxToolCalls,
        Duration runTimeout,
        int maxPeerCalls,
        boolean includeMemoryContext
) {

    public AgentProperties(
            String name,
            String description,
            int maxSteps,
            int maxToolCalls,
            Duration runTimeout
    ) {
        this(name, description, maxSteps, maxToolCalls, runTimeout, 4, false);
    }

    @ConstructorBinding
    public AgentProperties {
        if (name == null || name.isBlank()) {
            name = "Personal A2A Orchestrator";
        }
        if (description == null || description.isBlank()) {
            description = "Discovers peer A2A agents, inspects their skills, and delegates requests to gather data.";
        }
        if (maxSteps <= 0) {
            maxSteps = 6;
        }
        if (maxToolCalls <= 0) {
            maxToolCalls = 10;
        }
        if (runTimeout == null || runTimeout.isNegative() || runTimeout.isZero()) {
            runTimeout = Duration.ofSeconds(60);
        }
        if (maxPeerCalls <= 0) {
            maxPeerCalls = 4;
        }
    }

    @Configuration
    static class RuntimeBeans {
        @Bean
        Clock agentClock() {
            return Clock.systemUTC();
        }
    }
}
