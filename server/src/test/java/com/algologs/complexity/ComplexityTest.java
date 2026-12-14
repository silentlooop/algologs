package com.algologs.complexity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;

class ComplexityTest {

    @Test
    void namesMatchLlmBigEnum() {
        List<String> names = Arrays.stream(Complexity.values()).map(Enum::name).toList();
        assertEquals(List.of("O_1", "O_LOG_N", "O_N", "O_N_LOG_N", "O_N2", "O_N3", "O_2N"), names);
    }

    @ParameterizedTest
    @CsvSource({
        "O_1,       O(1)",
        "O_LOG_N,   O(log n)",
        "O_N,       O(n)",
        "O_N_LOG_N, O(n log n)",
        "O_N2,      O(n²)",
        "O_N3,      O(n³)",
        "O_2N,      O(2ⁿ)",
    })
    void displayStrings(Complexity c, String display) {
        assertEquals(display, c.display());
        assertEquals(c, Complexity.parse(display));
        assertEquals(c, Complexity.parse(c.name()));
        assertEquals(c, Complexity.parse(c.name().toLowerCase()));
    }

    @Test
    void parseRejectsUnknown() {
        assertThrows(IllegalArgumentException.class, () -> Complexity.parse("O(n!)"));
        assertThrows(IllegalArgumentException.class, () -> Complexity.parse(null));
    }

    @Test
    void orderIsByGrowthRate() {
        Complexity[] all = Complexity.values();
        for (int i = 1; i < all.length; i++) {
            assertTrue(all[i - 1].isSimplerThan(all[i]));
            assertFalse(all[i].isSimplerThan(all[i - 1]));
            assertTrue(all[i - 1].apply(1000) < all[i].apply(1000));
        }
    }

    @ParameterizedTest
    @EnumSource(Complexity.class)
    void logApplyMatchesApply(Complexity c) {
        for (double n : new double[] {16, 100, 1000}) {
            assertEquals(Math.log(c.apply(n)), c.logApply(n), 1e-9);
        }
    }

    @Test
    void logApplyDoesNotOverflowForExponential() {
        assertTrue(Double.isFinite(Complexity.O_2N.logApply(131_072)));
    }

    @Test
    void upToIsInclusive() {
        assertEquals(List.of(Complexity.O_1, Complexity.O_LOG_N, Complexity.O_N, Complexity.O_N_LOG_N, Complexity.O_N2),
                Complexity.upTo(Complexity.O_N2));
    }
}
