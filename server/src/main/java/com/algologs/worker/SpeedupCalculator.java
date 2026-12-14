package com.algologs.worker;

import com.algologs.complexity.Complexity;
import org.springframework.stereotype.Component;

/**
 * Computes the speedup of the optimized complexity over the measured worst case. Calculated,
 * never taken from the LLM.
 *
 * <p>{@code factor = f_measuredWorst(n) / f_optimizedWorst(n)} at {@code n = 1000}, using log base 2.
 * Returns {@code null} when there is no improvement (optimized &ge; measured) or either side is unknown.
 */
@Component
public class SpeedupCalculator {

    public static final int DEFAULT_AT_N = 1000;

    /** Speedup factor at input size {@code atN}. */
    public record Speedup(double factor, int atN) {}

    public Speedup calculate(Complexity measuredWorst, Complexity optimizedWorst) {
        return calculate(measuredWorst, optimizedWorst, DEFAULT_AT_N);
    }

    public Speedup calculate(Complexity measuredWorst, Complexity optimizedWorst, int atN) {
        if (measuredWorst == null || optimizedWorst == null) {
            return null;
        }
        if (!optimizedWorst.isSimplerThan(measuredWorst)) {
            return null;
        }
        double factor = measuredWorst.apply(atN) / optimizedWorst.apply(atN);
        return new Speedup(factor, atN);
    }
}
