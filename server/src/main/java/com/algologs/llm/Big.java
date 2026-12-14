package com.algologs.llm;

import com.algologs.complexity.Complexity;

/**
 * Complexity values the LLM may return (structured-output enum). Constant names are identical to
 * the shared {@link Complexity} enum, which owns the display strings and growth functions; this enum
 * only exists so the JSON schema sent to the model lists exactly these values.
 */
public enum Big {
    O_1,
    O_LOG_N,
    O_N,
    O_N_LOG_N,
    O_N2,
    O_N3,
    O_2N;

    /** The shared {@link Complexity} with the same name. */
    public Complexity toComplexity() {
        return Complexity.valueOf(name());
    }

    /** The {@code Big} with the same name as {@code complexity}. */
    public static Big from(Complexity complexity) {
        return valueOf(complexity.name());
    }

    /** Display form, e.g. {@code "O(n²)"}. */
    public String display() {
        return toComplexity().display();
    }
}
