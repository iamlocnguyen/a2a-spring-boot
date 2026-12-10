package dev.a2a.exception;

/**
 * Structured exception thrown during outbound A2A discovery or message calls.
 *
 * <p>Carries a short, safe machine-readable {@link Code} that can be surfaced to callers or LLM
 * tools without ever leaking internal URLs, IP addresses, bearer tokens, or remote stack traces.
 */
public class PeerCallException extends RuntimeException {

    /**
     * Safe error categories for outbound A2A operations.
     */
    public enum Code {
        INVALID_URL("invalid_url"),
        BLOCKED_HOST("blocked_host"),
        REDIRECT_BLOCKED("redirect_blocked"),
        TIMEOUT("timeout"),
        UNREACHABLE("unreachable"),
        TOO_LARGE("too_large"),
        UNSUPPORTED_STREAMING("unsupported_streaming"),
        UNSUPPORTED_AUTH("unsupported_auth"),
        HTTP_ERROR("http_error"),
        PROTOCOL_ERROR("protocol_error"),
        REMOTE_ERROR("remote_error"),
        TASK_INCOMPLETE("task_incomplete"),
        EMPTY_REPLY("empty_reply");

        private final String wireCode;

        Code(String wireCode) {
            this.wireCode = wireCode;
        }

        /**
         * Returns the lowercase snake_case error code safe to persist in {@code last_error} or return to LLM tools.
         */
        public String wireCode() {
            return wireCode;
        }
    }

    private final Code code;

    public PeerCallException(Code code, String safeMessage) {
        super(safeMessage);
        this.code = code;
    }

    public PeerCallException(Code code, String safeMessage, Throwable cause) {
        super(safeMessage, cause);
        this.code = code;
    }

    public Code getCode() {
        return code;
    }
}
