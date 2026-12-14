package com.algologs.llm;

import static org.assertj.core.api.Assertions.assertThat;

import com.algologs.complexity.Complexity;
import org.junit.jupiter.api.Test;

class BigTest {

    @Test
    void mapsOneToOneWithComplexityByName() {
        assertThat(Big.values()).hasSameSizeAs(Complexity.values());
        for (Big big : Big.values()) {
            assertThat(big.toComplexity().name()).isEqualTo(big.name());
            assertThat(Big.from(big.toComplexity())).isSameAs(big);
            assertThat(big.display()).isEqualTo(big.toComplexity().display());
        }
    }

    @Test
    void displayStrings() {
        assertThat(Big.O_N2.display()).isEqualTo("O(n²)");
        assertThat(Big.O_N_LOG_N.display()).isEqualTo("O(n log n)");
    }
}
