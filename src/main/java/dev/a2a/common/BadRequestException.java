package dev.a2a.common;

/**
 * Thrown when request parameters or payloads violate validation rules.
 */
public class BadRequestException extends RuntimeException {

    public BadRequestException(String message) {
        super(message);
    }
}
