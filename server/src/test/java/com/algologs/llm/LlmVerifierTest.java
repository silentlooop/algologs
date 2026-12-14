package com.algologs.llm;

import static org.assertj.core.api.Assertions.assertThat;

import com.algologs.complexity.Complexity;
import com.algologs.dto.ComplexitySummary;
import com.algologs.dto.Mismatch;
import com.algologs.llm.LlmVerifier.Verification;
import com.algologs.worker.ComplexityClassifier;
import com.algologs.worker.ComplexityClassifier.Classification;
import com.algologs.worker.ComplexityClassifier.ComplexityProfile;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import org.junit.jupiter.api.Test;

class LlmVerifierTest {

    private static Classification fit(Complexity c) {
        return new Classification(c, 0.9, false, false, List.of());
    }

    private static final Classification TOO_SLOW = new Classification(null, 0.0, false, true, List.of());

    private static ComplexityProfile measured(
            Classification best, Classification average, Classification worst, Classification space) {
        return new ComplexityProfile(best, average, worst, space, 0.9, false);
    }

    @Test
    void allCasesMatch_verifiedWithNoMismatches() {
        ComplexityProfile profile =
                measured(fit(Complexity.O_N2), fit(Complexity.O_N2), fit(Complexity.O_N2), fit(Complexity.O_1));

        Verification v = LlmVerifier.verify(profile, LlmTestData.BUBBLE_EXPECTED);

        assertThat(v.verified()).isTrue();
        assertThat(v.mismatches()).isEmpty();
    }

    @Test
    void bestAndSpaceDiffer_stillVerifiedButMismatchesListed() {
        // e.g. bubble sort with an early-exit flag: the LLM says best O(n), we measured O(n²)
        ComplexitySet expected = new ComplexitySet(Big.O_N, Big.O_N2, Big.O_N2, Big.O_N);
        ComplexityProfile profile =
                measured(fit(Complexity.O_N2), fit(Complexity.O_N2), fit(Complexity.O_N2), fit(Complexity.O_1));

        Verification v = LlmVerifier.verify(profile, expected);

        assertThat(v.verified()).isTrue();
        assertThat(v.mismatches())
                .containsExactly(
                        new Mismatch("best", "O(n²)", "O(n)"), new Mismatch("space", "O(1)", "O(n)"));
    }

    @Test
    void averageDiffers_notVerified() {
        ComplexityProfile profile = measured(
                fit(Complexity.O_N2), fit(Complexity.O_N_LOG_N), fit(Complexity.O_N2), fit(Complexity.O_1));

        Verification v = LlmVerifier.verify(profile, LlmTestData.BUBBLE_EXPECTED);

        assertThat(v.verified()).isFalse();
        assertThat(v.mismatches()).containsExactly(new Mismatch("average", "O(n log n)", "O(n²)"));
    }

    @Test
    void worstDiffers_notVerified() {
        ComplexityProfile profile =
                measured(fit(Complexity.O_N2), fit(Complexity.O_N2), fit(Complexity.O_N3), fit(Complexity.O_1));

        Verification v = LlmVerifier.verify(profile, LlmTestData.BUBBLE_EXPECTED);

        assertThat(v.verified()).isFalse();
        assertThat(v.mismatches()).containsExactly(new Mismatch("worst", "O(n³)", "O(n²)"));
    }

    @Test
    void everyCaseDiffers_allFourListedInOrder() {
        ComplexitySet expected = new ComplexitySet(Big.O_1, Big.O_LOG_N, Big.O_N, Big.O_N2);
        ComplexityProfile profile =
                measured(fit(Complexity.O_N2), fit(Complexity.O_N2), fit(Complexity.O_N2), fit(Complexity.O_1));

        Verification v = LlmVerifier.verify(profile, expected);

        assertThat(v.verified()).isFalse();
        assertThat(v.mismatches())
                .extracting(Mismatch::caseName)
                .containsExactly("best", "average", "worst", "space");
    }

    @Test
    void tooSlow_isConsistentWithCubicOrExponential_andDiffersFromSimplerClasses() {
        ComplexitySet expected = new ComplexitySet(Big.O_2N, Big.O_N3, Big.O_N2, Big.O_N);
        ComplexityProfile profile = measured(TOO_SLOW, TOO_SLOW, TOO_SLOW, fit(Complexity.O_N));

        Verification v = LlmVerifier.verify(profile, expected);

        assertThat(v.verified()).isFalse();
        assertThat(v.mismatches()).containsExactly(new Mismatch("worst", ComplexityClassifier.TOO_SLOW, "O(n²)"));
    }

    @Test
    void tooSlowEverywhereWithExponentialExpectation_isVerified() {
        ComplexitySet expected = new ComplexitySet(Big.O_2N, Big.O_2N, Big.O_2N, Big.O_N);
        ComplexityProfile profile = measured(TOO_SLOW, TOO_SLOW, TOO_SLOW, fit(Complexity.O_N));

        Verification v = LlmVerifier.verify(profile, expected);

        assertThat(v.verified()).isTrue();
        assertThat(v.mismatches()).isEmpty();
    }

    @Test
    void labels_acceptEnumNamesOrDisplayForm() {
        Verification v = LlmVerifier.verify(
                new ComplexitySummary("O(n²)", "O(n²)", "O(n²)", "O(1)"),
                new ComplexitySummary("O_N", "O_N2", "O(n²)", "o_1"));

        assertThat(v.verified()).isTrue();
        assertThat(v.mismatches()).containsExactly(new Mismatch("best", "O(n²)", "O(n)"));
    }

    @Test
    void labels_unknownCasesNeverMismatchButBlockVerification() {
        Verification v = LlmVerifier.verify(
                new ComplexitySummary("O(n)", "O(n²)", null, "O(1)"),
                new ComplexitySummary(null, "O(n²)", "O(n²)", "O(n)"));

        assertThat(v.verified()).isFalse();
        assertThat(v.mismatches()).containsExactly(new Mismatch("space", "O(1)", "O(n)"));
    }

    @Test
    void labels_missingSideIsUnverifiedWithoutMismatches() {
        ComplexitySummary measured = new ComplexitySummary("O(n)", "O(n)", "O(n)", "O(1)");

        assertThat(LlmVerifier.verify(measured, null)).isEqualTo(new LlmVerifier.Verification(false, List.of()));
        assertThat(LlmVerifier.verify(null, measured)).isEqualTo(new LlmVerifier.Verification(false, List.of()));
    }

    @Test
    void mismatchSerializesWithCaseKey() throws Exception {
        String json = new ObjectMapper().writeValueAsString(new Mismatch("best", "O(n²)", "O(n)"));

        assertThat(json).isEqualTo("{\"case\":\"best\",\"measured\":\"O(n²)\",\"expected\":\"O(n)\"}");
    }
}
