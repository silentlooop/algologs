package com.algologs.llm;

/**
 * Structured output of the single LLM call. The JSON schema sent to the model is derived from this
 * record, so field names and types are part of the contract.
 *
 * @param algorithmName e.g. "Bubble Sort"
 * @param category      algorithm category
 * @param expected      textbook complexity of THIS code as written
 * @param optimized     best achievable for the same problem
 * @param hint          at most 2 sentences, no code
 * @param confidence    0.0–1.0
 */
public record LlmInsight(
        String algorithmName,
        Category category,
        ComplexitySet expected,
        ComplexitySet optimized,
        String hint,
        double confidence) {

    /** True when the fields the rest of the pipeline relies on are present. */
    public boolean isComplete() {
        return algorithmName != null
                && !algorithmName.isBlank()
                && category != null
                && expected != null
                && expected.isComplete()
                && optimized != null
                && optimized.isComplete();
    }
}
