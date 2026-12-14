package com.algologs.worker;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.algologs.complexity.Complexity;
import com.algologs.worker.SpeedupCalculator.Speedup;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class SpeedupCalculatorTest {

    private static final double LOG2_1000 = Math.log(1000) / Math.log(2); // ≈ 9.9658

    private final SpeedupCalculator calculator = new SpeedupCalculator();

    @Test
    void quadraticToLinearithmicIsAboutHundredFoldAtThousand() {
        Speedup speedup = calculator.calculate(Complexity.O_N2, Complexity.O_N_LOG_N);
        assertNotNull(speedup);
        assertEquals(1000, speedup.atN());
        assertEquals(1000 / LOG2_1000, speedup.factor(), 1e-9);
        assertEquals(100, Math.round(speedup.factor()));
    }

    @ParameterizedTest
    @CsvSource({
        "O_N,       O_LOG_N,   100.343",
        "O_N,       O_1,       1000",
        "O_N2,      O_N,       1000",
        "O_N3,      O_N2,      1000",
        "O_N_LOG_N, O_N,       9.966",
        "O_LOG_N,   O_1,       9.966",
        "O_N2,      O_1,       1000000",
        "O_N3,      O_N_LOG_N, 100343.3",
    })
    void computesRatioOfGrowthFunctionsAtThousand(Complexity measured, Complexity optimized, double expected) {
        Speedup speedup = calculator.calculate(measured, optimized);
        assertNotNull(speedup);
        assertEquals(expected, speedup.factor(), expected * 1e-3);
    }

    @Test
    void exponentialToQuadraticIsFiniteAndHuge() {
        Speedup speedup = calculator.calculate(Complexity.O_2N, Complexity.O_N2);
        assertNotNull(speedup);
        assertTrue(Double.isFinite(speedup.factor()));
        assertEquals(Math.pow(2, 1000) / 1e6, speedup.factor(), speedup.factor() * 1e-9);
    }

    @ParameterizedTest
    @CsvSource({
        "O_N2,      O_N2",
        "O_N,       O_N",
        "O_1,       O_1",
        "O_N,       O_N2",
        "O_N_LOG_N, O_2N",
        "O_1,       O_LOG_N",
    })
    void returnsNullWhenOptimizedIsNotFaster(Complexity measured, Complexity optimized) {
        assertNull(calculator.calculate(measured, optimized));
    }

    @Test
    void returnsNullWhenEitherSideIsUnknown() {
        assertNull(calculator.calculate(null, Complexity.O_N));
        assertNull(calculator.calculate(Complexity.O_N2, null));
    }

    @Test
    void supportsCustomN() {
        Speedup speedup = calculator.calculate(Complexity.O_N2, Complexity.O_N, 50);
        assertEquals(50, speedup.atN());
        assertEquals(50, speedup.factor(), 1e-9);
    }
}
