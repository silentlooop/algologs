package com.algologs.complexity;

import java.util.Arrays;
import java.util.List;

/**
 * Shared complexity classes, ordered from simplest (slowest-growing) to most complex.
 *
 * <p>The constant names are identical to the LLM structured-output enum {@code com.algologs.llm.Big}
 * ({@code O_1, O_LOG_N, O_N, O_N_LOG_N, O_N2, O_N3, O_2N}), so converting between the two is a
 * plain name lookup: {@code Complexity.valueOf(big.name())} / {@code Big.valueOf(complexity.name())}.
 *
 * <p>{@link #display()} gives the human-readable form used in the API and database
 * (e.g. {@code "O(n²)"}); {@link #parse(String)} accepts either form.
 *
 * <p>{@link #ordinal()} order is meaningful: a lower ordinal grows more slowly.
 */
public enum Complexity {
    O_1("O(1)"),
    O_LOG_N("O(log n)"),
    O_N("O(n)"),
    O_N_LOG_N("O(n log n)"),
    O_N2("O(n²)"),
    O_N3("O(n³)"),
    O_2N("O(2ⁿ)");

    private static final double LN2 = Math.log(2);

    private final String display;

    Complexity(String display) {
        this.display = display;
    }

    /** Human-readable form, e.g. {@code "O(n log n)"}. */
    public String display() {
        return display;
    }

    /** Growth function f(n). {@code log} is base 2 and floored at 1 so that f(n) &gt; 0 for every n &ge; 1. */
    public double apply(double n) {
        return switch (this) {
            case O_1 -> 1.0;
            case O_LOG_N -> log2(n);
            case O_N -> n;
            case O_N_LOG_N -> n * log2(n);
            case O_N2 -> n * n;
            case O_N3 -> n * n * n;
            case O_2N -> Math.pow(2, n);
        };
    }

    /** Natural log of f(n); never overflows (useful for O(2ⁿ) at large n). */
    public double logApply(double n) {
        double ln = Math.log(n);
        return switch (this) {
            case O_1 -> 0.0;
            case O_LOG_N -> Math.log(log2(n));
            case O_N -> ln;
            case O_N_LOG_N -> ln + Math.log(log2(n));
            case O_N2 -> 2 * ln;
            case O_N3 -> 3 * ln;
            case O_2N -> n * LN2;
        };
    }

    public boolean isSimplerThan(Complexity other) {
        return ordinal() < other.ordinal();
    }

    /** Candidates from {@code O_1} up to and including {@code max}, simplest first. */
    public static List<Complexity> upTo(Complexity max) {
        return Arrays.stream(values()).filter(c -> c.ordinal() <= max.ordinal()).toList();
    }

    /** Parses either the enum name ({@code "O_N2"}, also case-insensitive) or the display form ({@code "O(n²)"}). */
    public static Complexity parse(String value) {
        if (value == null) {
            throw new IllegalArgumentException("Complexity value is null");
        }
        String trimmed = value.trim();
        for (Complexity c : values()) {
            if (c.name().equalsIgnoreCase(trimmed) || c.display.equals(trimmed)) {
                return c;
            }
        }
        throw new IllegalArgumentException("Unknown complexity: " + value);
    }

    private static double log2(double n) {
        return Math.max(1.0, Math.log(n) / LN2);
    }
}
