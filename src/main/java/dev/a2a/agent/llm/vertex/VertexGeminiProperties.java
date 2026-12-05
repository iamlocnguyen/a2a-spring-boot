package dev.a2a.agent.llm.vertex;

import java.net.URI;
import java.util.regex.Pattern;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.ConstructorBinding;

/**
 * Configuration for Vertex AI hosted Gemini tuned model endpoints (app.llm.vertex.*).
 */
@ConfigurationProperties("app.llm.vertex")
public record VertexGeminiProperties(
        String projectId,
        String location,
        String endpointId,
        String accessToken,
        String credentialsPath
) {

    private static final Pattern SAFE_SEGMENT = Pattern.compile("^[a-z0-9-]+$");
    private static final Pattern SAFE_ID = Pattern.compile("^[A-Za-z0-9_-]+$");

    @ConstructorBinding
    public VertexGeminiProperties {
        projectId = projectId == null ? "" : projectId.trim();
        location = location == null ? "" : location.trim();
        endpointId = endpointId == null ? "" : endpointId.trim();
        accessToken = accessToken == null ? "" : accessToken.trim();
        credentialsPath = credentialsPath == null ? "" : credentialsPath.trim();
    }

    public void validateForActiveProvider() {
        if (projectId.isBlank() || !SAFE_ID.matcher(projectId).matches()) {
            throw new IllegalStateException("app.llm.vertex.project-id must be configured when app.llm.provider=vertex.");
        }
        if (location.isBlank() || !SAFE_SEGMENT.matcher(location).matches()) {
            throw new IllegalStateException("app.llm.vertex.location must be a valid GCP region (e.g. us-central1, us, eu, global).");
        }
        if (endpointId.isBlank() || !SAFE_ID.matcher(endpointId).matches()) {
            throw new IllegalStateException("app.llm.vertex.endpoint-id must be configured when app.llm.provider=vertex.");
        }
        if (accessToken.isBlank() && credentialsPath.isBlank()) {
            throw new IllegalStateException(
                    "Vertex provider requires either VERTEX_ACCESS_TOKEN or GOOGLE_APPLICATION_CREDENTIALS (credentials-path)."
            );
        }
    }

    public URI baseUri() {
        if (!SAFE_SEGMENT.matcher(location).matches()) {
            throw new IllegalArgumentException("Invalid Vertex AI location: " + location);
        }
        return URI.create(switch (location) {
            case "global" -> "https://aiplatform.googleapis.com";
            case "us", "eu" -> "https://aiplatform." + location + ".rep.googleapis.com";
            default -> "https://" + location + "-aiplatform.googleapis.com";
        });
    }

    @Override
    public String toString() {
        return "VertexGeminiProperties[projectId=" + projectId
                + ", location=" + location
                + ", endpointId=" + endpointId + "]";
    }
}
