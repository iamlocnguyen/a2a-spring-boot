package dev.a2a.agent.llm;

/**
 * Safe exception for LLM provider failures without exposing secrets or raw HTTP bodies.
 */
public class LlmException extends RuntimeException {

    public enum Code {
        NOT_CONFIGURED,
        AUTH,
        RATE_LIMITED,
        UNAVAILABLE,
        BLOCKED,
        BAD_RESPONSE
    }

    private final Code code;

    public LlmException(Code code) {
        super("LLM provider error: " + code.name());
        this.code = code;
    }

    public Code code() {
        return code;
    }
}
