package dev.a2a.agent.training;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.ConstructorBinding;

/**
 * Configuration bounds for opt-in Vertex AI SFT dataset export.
 */
@ConfigurationProperties("app.agent.training.export")
public record TrainingExportProperties(
        boolean enabled,
        int maxExamples,
        int maxExampleBytes,
        int maxOutputBytes
) {

    @ConstructorBinding
    public TrainingExportProperties {
        if (maxExamples <= 0 || maxExamples > 500) {
            maxExamples = 500;
        }
        if (maxExampleBytes <= 0 || maxExampleBytes > 65536) {
            maxExampleBytes = 65536;
        }
        if (maxOutputBytes <= 0 || maxOutputBytes > 10 * 1024 * 1024) {
            maxOutputBytes = 10 * 1024 * 1024;
        }
    }

    public static TrainingExportProperties defaults() {
        return new TrainingExportProperties(false, 500, 65536, 10 * 1024 * 1024);
    }
}
