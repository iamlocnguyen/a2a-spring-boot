package dev.a2a.agent.memory;

import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Registers fallback EmbeddingClient when no provider-specific EmbeddingClient is active.
 */
@Configuration
@EnableConfigurationProperties(MemoryProperties.class)
public class MemoryConfig {

    @Bean
    @ConditionalOnMissingBean(EmbeddingClient.class)
    EmbeddingClient fallbackEmbeddingClient(MemoryProperties props) {
        return new NoOpEmbeddingClient(props);
    }
}
