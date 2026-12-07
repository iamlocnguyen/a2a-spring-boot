package dev.a2a.exception;

/**
 * Provider-neutral exception raised by {@link dev.a2a.service.ChatReplyGenerator} implementations
 * so {@link dev.a2a.service.ChatService} can map upstream LLM failures to safe HTTP statuses
 * without depending on vendor SDK exception types.
 */
public class ChatProviderException extends RuntimeException {

    /**
     * Categorizes upstream LLM failure modes for safe RFC 9457 ProblemDetail mapping.
     */
    public enum Kind {
        /** Upstream rate limit (HTTP 429) -> exposed to client as 503 Service Unavailable. */
        RATE_LIMITED,
        /** Upstream auth/permission misconfiguration (401/403) -> logged as ERROR, exposed as 502. */
        AUTH,
        /** Upstream request timeout or socket timeout -> exposed as 504 Gateway Timeout. */
        TIMEOUT,
        /** Upstream returned null or blank reply -> exposed as 502 Bad Gateway. */
        EMPTY_RESPONSE,
        /** Any other upstream 4xx/5xx or I/O failure -> exposed as 502 Bad Gateway. */
        UPSTREAM
    }

    private final Kind kind;

    /**
     * Creates a provider-neutral exception with a safe category and underlying cause.
     *
     * @param kind  Failure category used for HTTP status mapping.
     * @param cause Underlying SDK or I/O exception (may be {@code null} for empty responses).
     */
    public ChatProviderException(Kind kind, Throwable cause) {
        super(kind.name(), cause);
        this.kind = kind;
    }

    public Kind getKind() {
        return kind;
    }
}
