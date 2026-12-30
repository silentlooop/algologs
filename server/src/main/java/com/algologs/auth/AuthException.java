package com.algologs.auth;

/** A rejected sign-in or refresh, mapped to an {@code ErrorResponse} by {@code GlobalExceptionHandler}. */
public class AuthException extends RuntimeException {

    private final int status;
    private final String code;
    private final Integer remainingAttempts;

    public AuthException(int status, String code, String message) {
        this(status, code, message, null);
    }

    public AuthException(int status, String code, String message, Integer remainingAttempts) {
        super(message);
        this.status = status;
        this.code = code;
        this.remainingAttempts = remainingAttempts;
    }

    public int getStatus() {
        return status;
    }

    public String getCode() {
        return code;
    }

    public Integer getRemainingAttempts() {
        return remainingAttempts;
    }
}
