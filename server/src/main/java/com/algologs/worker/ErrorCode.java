package com.algologs.worker;

/**
 * Error codes of a {@code FAILED} analysis, stored by name in {@code analysis.error_code} and sent in
 * {@code ERROR} progress events.
 */
public enum ErrorCode {
    /** No {@code public class} found. */
    NO_PUBLIC_CLASS,
    /** No method named {@code solve}. */
    NO_SOLVE_METHOD,
    /** More than one {@code solve} (overloads are not allowed). */
    MULTIPLE_SOLVE_METHODS,
    /** A {@code solve} parameter type outside the supported list. */
    UNSUPPORTED_PARAMETER_TYPE,
    /** {@code javac} failed (or timed out); the message holds its output. */
    COMPILE_ERROR,
    /** User code threw; the message names the exception and the input size. */
    RUNTIME_EXCEPTION,
    /** The job exceeded its total time budget, or {@code solve} never returned. */
    TIMEOUT,
    /** The code references a blocked API (see {@code CodeGuard}). */
    FORBIDDEN_API,
    /** Not the user's fault: harness failure, crash of the child JVM, or a server error. */
    INTERNAL_ERROR;

    /** Maps a harness {@code ERROR} line's {@code errorCode}; {@code HARNESS_ERROR} and unknown codes become {@link #INTERNAL_ERROR}. */
    public static ErrorCode fromHarness(String code) {
        if (code == null) {
            return INTERNAL_ERROR;
        }
        return switch (code) {
            case "NO_SOLVE_METHOD" -> NO_SOLVE_METHOD;
            case "MULTIPLE_SOLVE_METHODS" -> MULTIPLE_SOLVE_METHODS;
            case "UNSUPPORTED_PARAMETER_TYPE" -> UNSUPPORTED_PARAMETER_TYPE;
            case "RUNTIME_EXCEPTION" -> RUNTIME_EXCEPTION;
            default -> INTERNAL_ERROR;
        };
    }
}
