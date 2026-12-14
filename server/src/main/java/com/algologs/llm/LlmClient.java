package com.algologs.llm;

/**
 * Provider-agnostic LLM client: one structured-output call per analysis. Swapping providers only
 * needs a new implementation. Implementations may block and may throw; callers go through
 * {@link LlmInsightService}, which applies the timeout and turns failures into "unavailable".
 */
public interface LlmClient {

    /**
     * @param code              the submitted Java class
     * @param parameterTypes    parameter types of {@code solve}, e.g. {@code "int[]"}
     * @param algorithmTypeHint the user's optional category hint (may be null)
     */
    LlmInsight analyze(String code, String parameterTypes, String algorithmTypeHint);
}
