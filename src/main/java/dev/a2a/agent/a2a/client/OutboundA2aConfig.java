package dev.a2a.agent.a2a.client;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Enables OutboundA2aProperties and registers A2A protocol adapters.
 */
@Configuration
@EnableConfigurationProperties(OutboundA2aProperties.class)
public class OutboundA2aConfig {

    @Bean
    A2aV10Adapter a2aV10Adapter() {
        return new A2aV10Adapter();
    }

    @Bean
    A2aV03Adapter a2aV03Adapter() {
        return new A2aV03Adapter();
    }
}
