package com.algologs.llm;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class PromptsTest {

    @Test
    void systemMessageIsTheFixedText() {
        assertThat(Prompts.SYSTEM_MESSAGE)
                .startsWith("You are an expert in algorithm analysis. You analyze a single Java method named"
                        + " `solve` and return ONLY the requested JSON.\n\nRules:\n1. Analyze the code exactly")
                .contains("\n3. Use only these complexity values: O_1, O_LOG_N, O_N, O_N_LOG_N, O_N2, O_N3, O_2N.\n")
                .endsWith("7. If you are unsure what the algorithm is, use algorithmName \"Custom Algorithm\""
                        + " and category OTHER, and lower your confidence.");
        assertThat(Prompts.SYSTEM_MESSAGE.lines()).hasSize(10);
    }

    @Test
    void userMessageFillsTheTemplate() {
        String message = Prompts.userMessage("public class A {}", "int[], int", "Searching");

        assertThat(message)
                .isEqualTo(
                        """
                        Analyze the method `solve` in this Java class.

                        Parameter types of solve: int[], int
                        User's category hint (may be wrong or empty): Searching

                        ```java
                        public class A {}
                        ```""");
    }

    @Test
    void nullHintRendersEmpty() {
        assertThat(Prompts.userMessage("x", "int", null))
                .contains("User's category hint (may be wrong or empty): \n");
    }

    @Test
    void placeholdersInsideUserCodeAreInsertedLiterally() {
        String code = "Map<Integer,Integer> m = new HashMap<>() {{ put(1, 2); }}; // {{parameterTypes}}";

        String message = Prompts.userMessage(code, "int", "");

        assertThat(message).contains(code).contains("Parameter types of solve: int\n");
    }
}
