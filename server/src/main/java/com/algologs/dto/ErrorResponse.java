package com.algologs.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.time.Instant;
import java.util.Map;

/**
 * Body of every 4xx/5xx API response.
 *
 * @param status HTTP status code
 * @param error short machine-readable reason, e.g. {@code VALIDATION_FAILED}, {@code RATE_LIMITED}
 * @param message human-readable message the client can show as-is
 * @param fieldErrors per-field validation messages (validation errors only)
 * @param remainingAttempts wrong sign-in codes still allowed (OTP errors only)
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record ErrorResponse(
        int status, String error, String message, Map<String, String> fieldErrors,
        Integer remainingAttempts, Instant timestamp) {

    public static ErrorResponse of(int status, String error, String message) {
        return new ErrorResponse(status, error, message, null, null, Instant.now());
    }
}
