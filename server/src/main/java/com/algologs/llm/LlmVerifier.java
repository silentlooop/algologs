package com.algologs.llm;

import com.algologs.worker.ComplexityClassifier.Classification;
import com.algologs.worker.ComplexityClassifier.ComplexityProfile;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.ArrayList;
import java.util.List;

/**
 * Compares the measured complexity with the LLM's expected complexity (pure function).
 *
 * <ul>
 *   <li>{@code verified} is true when the LLM's {@code expected.average} and {@code expected.worst}
 *       equal the measured average and worst.
 *   <li>{@code mismatches} lists every case (best, average, worst, space) that differs, in display
 *       form, e.g. {@code {case: "best", measured: "O(n²)", expected: "O(n)"}}.
 * </ul>
 *
 * A case the classifier could not fit ("too slow to measure further") never equals an expected
 * value, so it is reported as a mismatch with the classifier's label as the measured value.
 * The measurement is always the primary answer; this only annotates it.
 */
public final class LlmVerifier {

    /** One differing case. Serialized as {@code {"case": ..., "measured": ..., "expected": ...}}. */
    public record Mismatch(@JsonProperty("case") String caseName, String measured, String expected) {}

    /** Verification outcome; {@code mismatches} is empty when every case matches. */
    public record Verification(boolean verified, List<Mismatch> mismatches) {
        public Verification {
            mismatches = List.copyOf(mismatches);
        }
    }

    private LlmVerifier() {}

    public static Verification verify(ComplexityProfile measured, ComplexitySet expected) {
        List<Mismatch> mismatches = new ArrayList<>(4);
        compare("best", measured.best(), expected.best(), mismatches);
        boolean averageOk = compare("average", measured.average(), expected.average(), mismatches);
        boolean worstOk = compare("worst", measured.worst(), expected.worst(), mismatches);
        compare("space", measured.space(), expected.space(), mismatches);
        return new Verification(averageOk && worstOk, mismatches);
    }

    /** Returns whether the case matches; records a {@link Mismatch} otherwise. */
    private static boolean compare(
            String caseName, Classification measured, Big expected, List<Mismatch> mismatches) {
        boolean matches = !measured.tooSlow() && measured.complexity() == expected.toComplexity();
        if (!matches) {
            mismatches.add(new Mismatch(caseName, measured.label(), expected.display()));
        }
        return matches;
    }
}
