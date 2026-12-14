package com.algologs.llm;

final class LlmTestData {

    static final ComplexitySet BUBBLE_EXPECTED = new ComplexitySet(Big.O_N2, Big.O_N2, Big.O_N2, Big.O_1);
    static final ComplexitySet BUBBLE_OPTIMIZED =
            new ComplexitySet(Big.O_N, Big.O_N_LOG_N, Big.O_N_LOG_N, Big.O_1);

    static LlmInsight bubbleSort() {
        return new LlmInsight(
                "Bubble Sort",
                Category.SORTING,
                BUBBLE_EXPECTED,
                BUBBLE_OPTIMIZED,
                "Use a divide-and-conquer sort such as merge sort.",
                0.9);
    }

    private LlmTestData() {}
}
