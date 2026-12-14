package com.algologs.llm;

/** The fixed system message and user message template sent to the LLM. */
public final class Prompts {

    public static final String SYSTEM_MESSAGE =
            """
            You are an expert in algorithm analysis. You analyze a single Java method named `solve` and return ONLY the requested JSON.

            Rules:
            1. Analyze the code exactly as written, not the textbook version of the algorithm. If the code lacks an optimization (for example, bubble sort without an early-exit flag), its best case must reflect that.
            2. "expected" is the complexity of this exact code. "optimized" is the best known complexity for solving the same problem.
            3. Use only these complexity values: O_1, O_LOG_N, O_N, O_N_LOG_N, O_N2, O_N3, O_2N.
            4. "space" means auxiliary space, excluding the input itself.
            5. The hint is at most 2 sentences. Describe the idea of the improvement in plain words. Never write code, pseudocode, or method names to copy.
            6. If the code is already optimal, set optimized equal to expected and say so in the hint.
            7. If you are unsure what the algorithm is, use algorithmName "Custom Algorithm" and category OTHER, and lower your confidence.""";

    public static final String USER_MESSAGE_TEMPLATE =
            """
            Analyze the method `solve` in this Java class.

            Parameter types of solve: {{parameterTypes}}
            User's category hint (may be wrong or empty): {{algorithmTypeHint}}

            ```java
            {{code}}
            ```""";

    private Prompts() {}

    /**
     * Renders the user message. Substitution is a single pass, so user code containing
     * {@code {{...}}} is inserted literally and never re-interpreted as a placeholder.
     */
    public static String userMessage(String code, String parameterTypes, String algorithmTypeHint) {
        String[] keys = {"{{parameterTypes}}", "{{algorithmTypeHint}}", "{{code}}"};
        String[] values = {nullToEmpty(parameterTypes), nullToEmpty(algorithmTypeHint), nullToEmpty(code)};
        StringBuilder out = new StringBuilder(USER_MESSAGE_TEMPLATE.length() + values[2].length());
        int pos = 0;
        for (int i = 0; i < keys.length; i++) {
            int at = USER_MESSAGE_TEMPLATE.indexOf(keys[i], pos);
            out.append(USER_MESSAGE_TEMPLATE, pos, at).append(values[i]);
            pos = at + keys[i].length();
        }
        return out.append(USER_MESSAGE_TEMPLATE, pos, USER_MESSAGE_TEMPLATE.length()).toString();
    }

    private static String nullToEmpty(String s) {
        return s == null ? "" : s;
    }
}
