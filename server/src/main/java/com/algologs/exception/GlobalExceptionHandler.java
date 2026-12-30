package com.algologs.exception;

import com.algologs.auth.AuthException;
import com.algologs.dto.ErrorResponse;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.validation.FieldError;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

/** Maps exceptions to {@link ErrorResponse} bodies: validation 400, not found 404, 429, 503, else 500. */
@RestControllerAdvice
public class GlobalExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    @ExceptionHandler(MethodArgumentNotValidException.class)
    ResponseEntity<ErrorResponse> validation(MethodArgumentNotValidException e) {
        Map<String, String> fieldErrors = new LinkedHashMap<>();
        for (FieldError error : e.getBindingResult().getFieldErrors()) {
            fieldErrors.putIfAbsent(error.getField(), error.getDefaultMessage());
        }
        String message = fieldErrors.isEmpty() ? "Invalid request." : String.join("; ", fieldErrors.values());
        return respond(new ErrorResponse(
                400, "VALIDATION_FAILED", message, fieldErrors, null, Instant.now()));
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    ResponseEntity<ErrorResponse> unreadable(HttpMessageNotReadableException e) {
        return respond(ErrorResponse.of(400, "MALFORMED_REQUEST", "Request body is missing or is not valid JSON."));
    }

    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    ResponseEntity<ErrorResponse> typeMismatch(MethodArgumentTypeMismatchException e) {
        return respond(ErrorResponse.of(400, "BAD_PARAMETER", "Invalid value for '" + e.getName() + "'."));
    }

    @ExceptionHandler(AnalysisNotFoundException.class)
    ResponseEntity<ErrorResponse> notFound(AnalysisNotFoundException e) {
        return respond(ErrorResponse.of(404, "NOT_FOUND", e.getMessage()));
    }

    @ExceptionHandler(AnalysisBusyException.class)
    ResponseEntity<ErrorResponse> busy(AnalysisBusyException e) {
        return respond(ErrorResponse.of(409, "ANALYSIS_RUNNING", e.getMessage()));
    }

    @ExceptionHandler(RateLimitExceededException.class)
    ResponseEntity<ErrorResponse> rateLimited(RateLimitExceededException e) {
        return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS)
                .header(HttpHeaders.RETRY_AFTER, Long.toString(e.getRetryAfterSeconds()))
                .header("X-RateLimit-Remaining", "0")
                .body(ErrorResponse.of(429, "RATE_LIMITED", e.getMessage()));
    }

    @ExceptionHandler(AuthException.class)
    ResponseEntity<ErrorResponse> auth(AuthException e) {
        return respond(new ErrorResponse(
                e.getStatus(), e.getCode(), e.getMessage(), null, e.getRemainingAttempts(), Instant.now()));
    }

    @ExceptionHandler(QueueFullException.class)
    ResponseEntity<ErrorResponse> queueFull(QueueFullException e) {
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                .header(HttpHeaders.RETRY_AFTER, "60")
                .body(ErrorResponse.of(503, "QUEUE_FULL", e.getMessage()));
    }

    /**
     * Everything else. Spring MVC's own exceptions (404 no handler, 405, 406, 415, missing parameter, …)
     * carry their status; anything without one is a 500.
     */
    @ExceptionHandler(Exception.class)
    ResponseEntity<ErrorResponse> unexpected(Exception e) {
        if (e instanceof org.springframework.web.ErrorResponse withStatus) {
            int status = withStatus.getStatusCode().value();
            HttpStatus resolved = HttpStatus.resolve(status);
            String error = resolved != null ? resolved.name() : "HTTP_" + status;
            String message = status == 404 ? "Not found." : withStatus.getBody().getDetail();
            return ResponseEntity.status(status)
                    .headers(withStatus.getHeaders())
                    .body(ErrorResponse.of(status, error, message != null ? message : error));
        }
        log.error("Unhandled exception", e);
        return respond(ErrorResponse.of(500, "INTERNAL_ERROR", "Something went wrong on our side. Please try again."));
    }

    private static ResponseEntity<ErrorResponse> respond(ErrorResponse body) {
        return ResponseEntity.status(body.status()).body(body);
    }
}
