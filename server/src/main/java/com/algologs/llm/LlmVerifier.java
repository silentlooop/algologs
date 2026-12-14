package com.algologs.llm;

import com.algologs.complexity.Complexity;
import com.algologs.dto.ComplexitySummary;
import com.algologs.dto.Mismatch;
import com.algologs.worker.ComplexityClassifier.ComplexityProfile;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Compares the measured complexity with the LLM's expected complexity (pure function). This is the
 * single source of {@code verified} and {@code mismatches}: the worker calls it with the
 * classifier's {@link ComplexityProfile}, and {@code ResultAssembler} with the stored labels.
 *
 * <ul>
 *   <li>{@code verified} is true when the LLM's {@code expected.average} and {@code expected.worst}
 *       equal the measured average and worst.
 *   <li>{@code mismatches} lists every case (best, average, worst, space) where both values are
 *       known and differ, in display form, e.g. {@code {case: "best", measured: "O(n²)", expected:
 *       "O(n)"}}.
 * </ul>
 *
 * Values may be display labels ({@code "O(n²)"}) or enum names ({@code "O_N2"}). A measured value
 * that is not a complexity class is the classifier's "≥ O(n³) or exponential (too slow to measure
 * further)" result: it is consistent with an expected O(n³) or O(2ⁿ) and differs from anything
 * else. The measurement is always the primary answer; this only annotates it.
 */
public final class LlmVerifier {

    /** Verification outcome; {@code mismatches} is empty when every known case matches. */
    public record Verification(boolean verified, List<Mismatch> mismatches) {
        public Verification {
            mismatches = List.copyOf(mismatches);
        }
    }

    private LlmVerifier() {}

    /** Worker entry point: classifier output vs. the LLM's structured {@code expected}. */
    public static Verification verify(ComplexityProfile measured, ComplexitySet expected) {
        return verify(
                new ComplexitySummary(
                        measured.best().label(),
                        measured.average().label(),
                        measured.worst().label(),
                        measured.space().label()),
                new ComplexitySummary(
                        display(expected.best()),
                        display(expected.average()),
                        display(expected.worst()),
                        display(expected.space())));
    }

    /**
     * Label-level entry point (e.g. values read back from the database). Either argument may be
     * {@code null}, and so may individual cases; unknown cases never produce a mismatch and an
     * unknown average or worst makes the result unverified.
     */
    public static Verification verify(ComplexitySummary measured, ComplexitySummary expected) {
        if (measured == null || expected == null) {
            return new Verification(false, List.of());
        }
        List<Mismatch> mismatches = new ArrayList<>(4);
        compare("best", measured.best(), expected.best(), mismatches);
        boolean averageOk = compare("average", measured.average(), expected.average(), mismatches);
        boolean worstOk = compare("worst", measured.worst(), expected.worst(), mismatches);
        compare("space", measured.space(), expected.space(), mismatches);
        return new Verification(averageOk && worstOk, mismatches);
    }

    /** Returns whether the case is known on both sides and matches; records a {@link Mismatch} if it differs. */
    private static boolean compare(String caseName, String measured, String expected, List<Mismatch> mismatches) {
        if (isBlank(measured) || isBlank(expected)) {
            return false;
        }
        Optional<Complexity> expectedClass = parse(expected);
        Optional<Complexity> measuredClass = parse(measured);
        boolean matches;
        if (measuredClass.isPresent()) {
            matches = measuredClass.equals(expectedClass);
        } else { // too slow to measure: at least O(n³)
            matches = expectedClass.map(c -> !c.isSimplerThan(Complexity.O_N3)).orElse(false);
        }
        if (!matches) {
            mismatches.add(new Mismatch(
                    caseName,
                    measuredClass.map(Complexity::display).orElse(measured.trim()),
                    expectedClass.map(Complexity::display).orElse(expected.trim())));
        }
        return matches;
    }

    private static Optional<Complexity> parse(String value) {
        try {
            return Optional.of(Complexity.parse(value));
        } catch (IllegalArgumentException e) {
            return Optional.empty();
        }
    }

    private static String display(Big big) {
        return big == null ? null : big.display();
    }

    private static boolean isBlank(String s) {
        return s == null || s.isBlank();
    }
}
