package dev.a2a.agent.a2a.client;

/**
 * Safe, sanitized exception representing failures during outbound A2A discovery or invocation.
 * Never exposes raw upstream bodies, resolved IPs, or peer credentials.
 */
public class PeerCallException extends RuntimeException {

    public enum Code {
        URL_BLOCKED,
        UNSUPPORTED_INTERFACE,
        PEER_AUTH_FAILED,
        PEER_ERROR,
        INVALID_RESPONSE,
        TOO_LARGE,
        TIMEOUT
    }

    private final Code code;

    public PeerCallException(Code code, String message) {
        super(message);
        this.code = code;
    }

    public PeerCallException(Code code, String message, Throwable cause) {
        super(message, cause);
        this.code = code;
    }

    public Code code() {
        return code;
    }
}
