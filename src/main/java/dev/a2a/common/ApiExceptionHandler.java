package dev.a2a.common;

import dev.a2a.agent.a2a.client.PeerCallException;
import dev.a2a.agent.llm.LlmException;
import java.net.URI;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.validation.FieldError;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

/**
 * Translates exceptions into RFC 9457 ProblemDetail responses without leaking internals.
 */
@RestControllerAdvice
public class ApiExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(ApiExceptionHandler.class);

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ProblemDetail handleValidation(MethodArgumentNotValidException ex) {
        Map<String, String> fieldErrors = new LinkedHashMap<>();
        for (FieldError error : ex.getBindingResult().getFieldErrors()) {
            fieldErrors.putIfAbsent(error.getField(), error.getDefaultMessage());
        }
        ProblemDetail problem = createProblem(
                HttpStatus.BAD_REQUEST,
                "validation-error",
                "Validation Failed",
                "One or more fields failed validation."
        );
        problem.setProperty("errors", fieldErrors);
        return problem;
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ProblemDetail handleUnreadableMessage(HttpMessageNotReadableException ex) {
        return createProblem(
                HttpStatus.BAD_REQUEST,
                "invalid-payload",
                "Invalid Request Body",
                "Malformed JSON request or unsupported field value."
        );
    }

    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    public ProblemDetail handleTypeMismatch(MethodArgumentTypeMismatchException ex) {
        return createProblem(
                HttpStatus.BAD_REQUEST,
                "invalid-parameter",
                "Invalid Parameter",
                "Invalid value for parameter '" + ex.getName() + "'."
        );
    }

    @ExceptionHandler(MissingServletRequestParameterException.class)
    public ProblemDetail handleMissingParam(MissingServletRequestParameterException ex) {
        return createProblem(
                HttpStatus.BAD_REQUEST,
                "missing-parameter",
                "Missing Parameter",
                "Required parameter '" + ex.getParameterName() + "' is missing."
        );
    }

    @ExceptionHandler(BadRequestException.class)
    public ProblemDetail handleBadRequest(BadRequestException ex) {
        return createProblem(HttpStatus.BAD_REQUEST, "bad-request", "Bad Request", ex.getMessage());
    }

    @ExceptionHandler(NotFoundException.class)
    public ProblemDetail handleNotFound(NotFoundException ex) {
        return createProblem(HttpStatus.NOT_FOUND, "not-found", "Resource Not Found", ex.getMessage());
    }

    @ExceptionHandler({ConflictException.class, OptimisticLockingFailureException.class})
    public ProblemDetail handleConflict(Exception ex) {
        String detail = ex instanceof ConflictException
                ? ex.getMessage()
                : "The task was modified by another request. Please refresh and retry.";
        return createProblem(HttpStatus.CONFLICT, "conflict", "Conflict", detail);
    }

    @ExceptionHandler(LlmException.class)
    public ProblemDetail handleLlm(LlmException ex) {
        return switch (ex.code()) {
            case NOT_CONFIGURED -> createProblem(
                    HttpStatus.SERVICE_UNAVAILABLE,
                    "llm-not-configured",
                    "LLM Not Configured",
                    "Gemini API key is not configured on the server."
            );
            case RATE_LIMITED -> createProblem(
                    HttpStatus.TOO_MANY_REQUESTS,
                    "llm-rate-limited",
                    "Rate Limited",
                    "LLM provider rate limit exceeded. Please try again later."
            );
            case BLOCKED -> createProblem(
                    HttpStatus.BAD_REQUEST,
                    "llm-blocked",
                    "Request Blocked",
                    "The request was blocked by the LLM safety policy."
            );
            case AUTH, BAD_RESPONSE -> createProblem(
                    HttpStatus.BAD_GATEWAY,
                    "llm-bad-gateway",
                    "LLM Gateway Error",
                    "LLM provider rejected the request or returned an invalid response."
            );
            case UNAVAILABLE -> createProblem(
                    HttpStatus.SERVICE_UNAVAILABLE,
                    "llm-unavailable",
                    "LLM Unavailable",
                    "LLM provider is temporarily unavailable."
            );
        };
    }

    @ExceptionHandler(HttpMediaTypeNotSupportedException.class)
    public ProblemDetail handleUnsupportedMediaType(HttpMediaTypeNotSupportedException ex) {
        return createProblem(
                HttpStatus.UNSUPPORTED_MEDIA_TYPE,
                "unsupported-media-type",
                "Unsupported Media Type",
                "Content-Type must be application/json."
        );
    }

    @ExceptionHandler(HttpRequestMethodNotSupportedException.class)
    public ProblemDetail handleMethodNotSupported(HttpRequestMethodNotSupportedException ex) {
        return createProblem(
                HttpStatus.METHOD_NOT_ALLOWED,
                "method-not-allowed",
                "Method Not Allowed",
                "HTTP method '" + ex.getMethod() + "' is not supported for this endpoint."
        );
    }

    @ExceptionHandler(PeerCallException.class)
    public ProblemDetail handlePeerCall(PeerCallException ex) {
        return switch (ex.code()) {
            case URL_BLOCKED -> createProblem(
                    HttpStatus.BAD_REQUEST,
                    "peer-url-blocked",
                    "Peer URL Blocked",
                    ex.getMessage()
            );
            case TIMEOUT -> createProblem(
                    HttpStatus.GATEWAY_TIMEOUT,
                    "peer-timeout",
                    "Peer Timeout",
                    ex.getMessage()
            );
            case PEER_AUTH_FAILED, UNSUPPORTED_INTERFACE, PEER_ERROR, INVALID_RESPONSE, TOO_LARGE -> createProblem(
                    HttpStatus.BAD_GATEWAY,
                    "peer-bad-gateway",
                    "Peer Gateway Error",
                    ex.getMessage()
            );
        };
    }

    @ExceptionHandler(DataIntegrityViolationException.class)
    public ProblemDetail handleDataIntegrity(DataIntegrityViolationException ex) {
        String msg = ex.getMostSpecificCause() != null ? ex.getMostSpecificCause().getMessage() : ex.getMessage();
        if (msg != null && msg.toLowerCase(Locale.ROOT).contains("uk_peer_agent_name")) {
            return createProblem(
                    HttpStatus.CONFLICT,
                    "conflict",
                    "Conflict",
                    "A peer agent with that name already exists."
            );
        }
        return handleDataAccess(ex);
    }

    @ExceptionHandler(DataAccessException.class)
    public ProblemDetail handleDataAccess(DataAccessException ex) {
        log.error("Database access failure", ex);
        return createProblem(
                HttpStatus.SERVICE_UNAVAILABLE,
                "database-unavailable",
                "Service Unavailable",
                "Database service is temporarily unavailable."
        );
    }

    @ExceptionHandler(Exception.class)
    public ProblemDetail handleUnexpected(Exception ex) {
        log.error("Unhandled exception", ex);
        return createProblem(
                HttpStatus.INTERNAL_SERVER_ERROR,
                "internal-error",
                "Internal Server Error",
                "An unexpected internal error occurred."
        );
    }

    private ProblemDetail createProblem(HttpStatus status, String slug, String title, String detail) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(status, detail);
        problem.setType(URI.create("https://a2a.dev/errors/" + slug));
        problem.setTitle(title);
        problem.setProperty("timestamp", Instant.now().toString());
        return problem;
    }
}
