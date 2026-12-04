package dev.a2a.common;

/**
 * Thrown when an update conflicts with the current resource version or state.
 */
public class ConflictException extends RuntimeException {

    public ConflictException(String message) {
        super(message);
    }
}
