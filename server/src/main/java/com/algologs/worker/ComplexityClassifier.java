package com.algologs.worker;

import com.algologs.complexity.Complexity;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import org.springframework.stereotype.Component;

/**
 * Classifies empirical growth curves into a {@link Complexity} class. Pure function: no I/O,
 * no state beyond the immutable thresholds.
 *
 * <p><b>Method:</b> for every candidate f, compute ratios rᵢ = measuredᵢ / f(nᵢ). If f is the true
 * growth the ratios are roughly constant, so the score is their coefficient of variation
 * (std / mean). The lowest score wins. Ratios are computed in log space and rescaled before
 * exponentiating, so O(2ⁿ) at large n cannot overflow (CV is scale invariant).
 *
 * <p><b>Robustness rules:</b>
 * <ul>
 *   <li>Fewer than {@code minPoints} (5) sizes → the {@link #TOO_SLOW} result.</li>
 *   <li>Time samples below {@code minTimeMs} (0.05 ms) are overhead-dominated and ignored. If that
 *       leaves fewer than {@value #MIN_FIT_POINTS} sizes (e.g. a batched O(1)/O(log n) method that
 *       is nanoseconds at every size) the filter is not applied, since discarding everything would
 *       make classification impossible.</li>
 *   <li>Confidence = 1 − best/secondBest, clamped to [0, 1]. Below {@code uncertainBelow} (0.15)
 *       the simpler of the two top candidates is reported and {@code uncertain = true}.</li>
 *   <li>Memory: below {@code flatMemoryBytes} (1 KB) at every size → O(1); otherwise the same
 *       method with candidates O(1) … O(n²).</li>
 * </ul>
 */
@Component
public class ComplexityClassifier {

    /** Exact result string from the spec for a shape that stopped before enough sizes were measured. */
    public static final String TOO_SLOW = "≥ O(n³) or exponential (too slow to measure further)";

    public static final int DEFAULT_MIN_POINTS = 5;
    public static final double DEFAULT_MIN_TIME_MS = 0.05;
    public static final double DEFAULT_UNCERTAIN_BELOW = 0.15;
    public static final long DEFAULT_FLAT_MEMORY_BYTES = 1024;

    /** Minimum sizes left after the noise filter for the filter to be applied. */
    static final int MIN_FIT_POINTS = 3;

    private static final List<Complexity> TIME_CANDIDATES = List.of(Complexity.values());
    private static final List<Complexity> MEMORY_CANDIDATES = Complexity.upTo(Complexity.O_N2);

    private final int minPoints;
    private final double minTimeMs;
    private final double uncertainBelow;
    private final long flatMemoryBytes;

    public ComplexityClassifier() {
        this(DEFAULT_MIN_POINTS, DEFAULT_MIN_TIME_MS, DEFAULT_UNCERTAIN_BELOW, DEFAULT_FLAT_MEMORY_BYTES);
    }

    public ComplexityClassifier(int minPoints, double minTimeMs, double uncertainBelow, long flatMemoryBytes) {
        if (minPoints < 2) {
            throw new IllegalArgumentException("minPoints must be >= 2");
        }
        this.minPoints = minPoints;
        this.minTimeMs = minTimeMs;
        this.uncertainBelow = uncertainBelow;
        this.flatMemoryBytes = flatMemoryBytes;
    }

    /** One measurement: input size {@code n} and a value (time in ms, or allocated bytes). */
    public record Sample(long n, double value) {}

    /** Score of a single candidate (coefficient of variation of the ratios; lower is better). */
    public record Score(Complexity complexity, double cv) {}

    /**
     * Classification of one curve.
     *
     * @param complexity the chosen class, or {@code null} when {@code tooSlow}
     * @param confidence 1 − best/secondBest in [0, 1] (1 for the flat-memory rule, 0 when too slow)
     * @param uncertain  confidence was below the threshold and the simpler class was preferred
     * @param tooSlow    fewer than the minimum number of sizes were measured
     * @param scores     candidate scores, best first (empty when not fitted)
     */
    public record Classification(
            Complexity complexity, double confidence, boolean uncertain, boolean tooSlow, List<Score> scores) {

        public Classification {
            scores = List.copyOf(scores);
        }

        static Classification tooSlowResult() {
            return new Classification(null, 0.0, false, true, List.of());
        }

        /** Display label: {@code "O(n²)"} etc., or {@link #TOO_SLOW}. */
        public String label() {
            return tooSlow ? TOO_SLOW : complexity.display();
        }
    }

    /**
     * Job-level summary. {@code best} = SORTED, {@code average} = RANDOM, {@code worst} = REVERSED,
     * {@code space} = memory of RANDOM. {@code confidence} is the minimum confidence of the classified
     * time cases and {@code uncertain} is true if any time case is uncertain.
     */
    public record ComplexityProfile(
            Classification best,
            Classification average,
            Classification worst,
            Classification space,
            double confidence,
            boolean uncertain) {}

    /** Classifies a time curve (values in milliseconds). */
    public Classification classifyTime(List<Sample> samples) {
        if (samples == null || samples.size() < minPoints) {
            return Classification.tooSlowResult();
        }
        List<Sample> usable = samples.stream().filter(s -> s.value() >= minTimeMs).toList();
        if (usable.size() < MIN_FIT_POINTS) {
            usable = samples;
        }
        return fit(usable, TIME_CANDIDATES);
    }

    /** Classifies a memory curve (values in allocated bytes). */
    public Classification classifyMemory(List<Sample> samples) {
        if (samples != null && !samples.isEmpty()
                && samples.stream().allMatch(s -> s.value() < flatMemoryBytes)) {
            return new Classification(Complexity.O_1, 1.0, false, false, List.of());
        }
        if (samples == null || samples.size() < minPoints) {
            return Classification.tooSlowResult();
        }
        return fit(samples, MEMORY_CANDIDATES);
    }

    /**
     * Builds the best/average/worst/space profile. For order-less input types pass {@code null}
     * (or an empty list) for {@code sorted} and {@code reversed}; RANDOM is then used for all three.
     */
    public ComplexityProfile profile(
            List<Sample> sortedTime, List<Sample> randomTime, List<Sample> reversedTime, List<Sample> randomMemory) {
        Classification average = classifyTime(randomTime);
        Classification best = isEmpty(sortedTime) ? average : classifyTime(sortedTime);
        Classification worst = isEmpty(reversedTime) ? average : classifyTime(reversedTime);
        Classification space = classifyMemory(randomMemory);

        double confidence = 1.0;
        boolean uncertain = false;
        boolean anyClassified = false;
        for (Classification c : List.of(best, average, worst)) {
            if (!c.tooSlow()) {
                anyClassified = true;
                confidence = Math.min(confidence, c.confidence());
                uncertain |= c.uncertain();
            }
        }
        return new ComplexityProfile(best, average, worst, space, anyClassified ? confidence : 0.0, uncertain);
    }

    private Classification fit(List<Sample> samples, List<Complexity> candidates) {
        List<Score> scores = new ArrayList<>(candidates.size());
        for (Complexity c : candidates) {
            scores.add(new Score(c, coefficientOfVariation(samples, c)));
        }
        // Lowest CV first; ties broken toward the simpler class.
        scores.sort(Comparator.comparingDouble(Score::cv)
                .thenComparingInt(s -> s.complexity().ordinal()));

        Score best = scores.get(0);
        Score second = scores.get(1);
        double confidence = second.cv() > 0 ? clamp(1.0 - best.cv() / second.cv()) : 0.0;

        if (confidence < uncertainBelow) {
            Complexity simpler = best.complexity().isSimplerThan(second.complexity())
                    ? best.complexity()
                    : second.complexity();
            return new Classification(simpler, confidence, true, false, scores);
        }
        return new Classification(best.complexity(), confidence, false, false, scores);
    }

    /** CV of measured/f(n), computed in log space and rescaled to avoid overflow. */
    static double coefficientOfVariation(List<Sample> samples, Complexity f) {
        int k = samples.size();
        double[] logRatios = new double[k];
        double max = Double.NEGATIVE_INFINITY;
        for (int i = 0; i < k; i++) {
            Sample s = samples.get(i);
            // Clamp non-positive values (e.g. baseline-subtracted memory) to a tiny positive number.
            double v = Math.max(s.value(), 1e-9);
            logRatios[i] = Math.log(v) - f.logApply(Math.max(1, s.n()));
            max = Math.max(max, logRatios[i]);
        }
        double sum = 0;
        double[] r = new double[k];
        for (int i = 0; i < k; i++) {
            r[i] = Math.exp(logRatios[i] - max);
            sum += r[i];
        }
        double mean = sum / k;
        double var = 0;
        for (double x : r) {
            var += (x - mean) * (x - mean);
        }
        double std = Math.sqrt(var / k);
        return mean > 0 ? std / mean : Double.POSITIVE_INFINITY;
    }

    private static double clamp(double v) {
        if (Double.isNaN(v)) {
            return 0.0;
        }
        return Math.max(0.0, Math.min(1.0, v));
    }

    private static boolean isEmpty(List<?> list) {
        return list == null || list.isEmpty();
    }
}
