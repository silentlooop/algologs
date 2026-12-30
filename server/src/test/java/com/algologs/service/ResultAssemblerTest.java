package com.algologs.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

import com.algologs.dto.AnalysisResultDto;
import com.algologs.dto.DataPoint;
import com.algologs.dto.Mismatch;
import com.algologs.entity.Analysis;
import com.algologs.entity.AnalysisStatus;
import com.algologs.entity.Measurement;
import com.algologs.repository.MeasurementRepository;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

/** Pure mapping tests (no database). */
class ResultAssemblerTest {

    static final String TOO_SLOW = "≥ O(n³) or exponential (too slow to measure further)";

    static final String BUBBLE_INSIGHT = """
            {"algorithmName":"Bubble Sort","category":"SORTING",
             "expected":{"best":"O_N","average":"O_N2","worst":"O_N2","space":"O_1"},
             "optimized":{"best":"O_N","average":"O_N_LOG_N","worst":"O_N_LOG_N","space":"O_1"},
             "hint":"Use a divide-and-conquer sort.","confidence":0.9}
            """;

    private final MeasurementRepository repo = mock(MeasurementRepository.class);
    private final ObjectMapper mapper = new ObjectMapper()
            .registerModule(new JavaTimeModule())
            .disable(com.fasterxml.jackson.databind.SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
    private final ResultAssembler assembler = new ResultAssembler(repo, mapper);

    @Test
    void mapsDoneAnalysisWithLlmInsight() {
        Analysis a = doneBubbleSort();
        a.setLlmInsight(BUBBLE_INSIGHT);

        AnalysisResultDto dto = assembler.toDto(a, List.of(
                new Measurement(7L, "REVERSED", 32, 0.4, 0),
                new Measurement(7L, "RANDOM", 16, 0.1, 0),
                new Measurement(7L, "SORTED", 32, 0.3, 0),
                new Measurement(7L, "SORTED", 16, 0.08, 0)));
        verifyNoInteractions(repo);

        assertThat(dto.publicId()).isNotNull();
        assertThat(dto.status()).isEqualTo(AnalysisStatus.DONE);
        assertThat(dto.llmAvailable()).isTrue();
        assertThat(dto.algorithmName()).isEqualTo("Bubble Sort");
        assertThat(dto.category()).isEqualTo("SORTING");
        assertThat(dto.hint()).isEqualTo("Use a divide-and-conquer sort.");
        assertThat(dto.measured().best()).isEqualTo("O(n²)");
        assertThat(dto.measured().space()).isEqualTo("O(1)");
        assertThat(dto.expected().best()).isEqualTo("O(n)");
        assertThat(dto.expected().average()).isEqualTo("O(n²)");
        assertThat(dto.optimized().worst()).isEqualTo("O(n log n)");
        assertThat(dto.verified()).isTrue();
        assertThat(dto.mismatches()).containsExactly(new Mismatch("best", "O(n²)", "O(n)"));
        assertThat(dto.speedup().factor()).isEqualTo(100.3);
        assertThat(dto.speedup().atN()).isEqualTo(1000);
        assertThat(dto.confidence()).isEqualTo(0.8);
        assertThat(dto.uncertain()).isFalse();
        // shape order SORTED, RANDOM, REVERSED, then n ascending
        assertThat(dto.timeCurve()).containsExactly(
                new DataPoint("SORTED", 16, 0.08),
                new DataPoint("SORTED", 32, 0.3),
                new DataPoint("RANDOM", 16, 0.1),
                new DataPoint("REVERSED", 32, 0.4));
        assertThat(dto.memoryCurve()).hasSize(4);
        assertThat(dto.createdAt()).isEqualTo(Instant.parse("2026-12-14T10:00:00Z"));
        assertThat(dto.finishedAt()).isEqualTo(Instant.parse("2026-12-14T10:01:00Z"));
    }

    @Test
    void memoryCurveUsesAllocatedBytes() {
        AnalysisResultDto dto = assembler.toDto(doneBubbleSort(), List.of(new Measurement(7L, "RANDOM", 64, 1.5, 2048)));
        assertThat(dto.memoryCurve()).containsExactly(new DataPoint("RANDOM", 64, 2048.0));
        assertThat(dto.timeCurve()).containsExactly(new DataPoint("RANDOM", 64, 1.5));
    }

    @Test
    void llmUnavailableHidesInsightFields() {
        Analysis a = doneBubbleSort();
        a.setLlmInsight(null);
        a.setVerified(null);

        AnalysisResultDto dto = assembler.toDto(a, List.of());

        assertThat(dto.llmAvailable()).isFalse();
        assertThat(dto.algorithmName()).isNull();
        assertThat(dto.category()).isNull();
        assertThat(dto.expected()).isNull();
        assertThat(dto.optimized()).isNull();
        assertThat(dto.hint()).isNull();
        assertThat(dto.verified()).isNull();
        assertThat(dto.mismatches()).isEmpty();
        assertThat(dto.measured().worst()).isEqualTo("O(n²)");
        assertThat(dto.timeCurve()).isEmpty();
        assertThat(dto.memoryCurve()).isEmpty();
    }

    @Test
    void malformedLlmJsonIsTreatedAsUnavailable() {
        Analysis a = doneBubbleSort();
        a.setLlmInsight("not json {");
        assertThat(assembler.toDto(a, List.of()).llmAvailable()).isFalse();
        a.setLlmInsight("\"just a string\"");
        assertThat(assembler.toDto(a, List.of()).llmAvailable()).isFalse();
    }

    @Test
    void acceptsDisplayFormInLlmJson() {
        Analysis a = doneBubbleSort();
        a.setLlmInsight("""
                {"algorithmName":"X","expected":{"best":"O(n²)","average":"O(n²)","worst":"O(n²)","space":"O(1)"}}
                """);
        AnalysisResultDto dto = assembler.toDto(a, List.of());
        assertThat(dto.expected().best()).isEqualTo("O(n²)");
        assertThat(dto.optimized()).isNull();
        assertThat(dto.mismatches()).isEmpty();
    }

    @Test
    void queuedAnalysisHasNullSummariesAndNoSpeedup() {
        Analysis a = new Analysis("class X {}", "a".repeat(64), "127.0.0.1");
        ReflectionTestUtils.setField(a, "id", 3L);

        AnalysisResultDto dto = assembler.toDto(a, List.of());

        assertThat(dto.status()).isEqualTo(AnalysisStatus.QUEUED);
        assertThat(dto.measured()).isNull();
        assertThat(dto.speedup()).isNull();
        assertThat(dto.uncertain()).isFalse();
        assertThat(dto.mismatches()).isEmpty();
        assertThat(dto.finishedAt()).isNull();
    }

    @Test
    void failedAnalysisCarriesErrorCodeAndMessage() {
        Analysis a = new Analysis("class X {}", "a".repeat(64), null);
        a.setStatus(AnalysisStatus.FAILED);
        a.setErrorCode("COMPILE_ERROR");
        a.setErrorMessage("X.java:1: error: ';' expected");

        AnalysisResultDto dto = assembler.toDto(a, List.of());

        assertThat(dto.status()).isEqualTo(AnalysisStatus.FAILED);
        assertThat(dto.errorCode()).isEqualTo("COMPILE_ERROR");
        assertThat(dto.errorMessage()).contains("';' expected");
    }

    @Test
    void tooSlowIsConsistentWithCubicOrExponentialExpectation() {
        Analysis a = doneBubbleSort();
        a.setMeasuredBest(TOO_SLOW);
        a.setMeasuredAverage(TOO_SLOW);
        a.setMeasuredWorst(TOO_SLOW);
        a.setLlmInsight("""
                {"algorithmName":"X","expected":{"best":"O_2N","average":"O_N3","worst":"O_N2","space":"O_1"}}
                """);

        AnalysisResultDto dto = assembler.toDto(a, List.of());

        assertThat(dto.mismatches()).containsExactly(new Mismatch("worst", TOO_SLOW, "O(n²)"));
        assertThat(dto.verified()).isFalse();
    }

    @Test
    void verifiedComesFromTheVerifierNotTheStoredColumn() {
        Analysis a = doneBubbleSort();
        a.setVerified(true); // stale/inconsistent stored value
        a.setMeasuredWorst("O(n³)");
        a.setLlmInsight(BUBBLE_INSIGHT);

        AnalysisResultDto dto = assembler.toDto(a, List.of());

        assertThat(dto.verified()).isFalse();
        assertThat(dto.mismatches())
                .containsExactly(new Mismatch("best", "O(n²)", "O(n)"), new Mismatch("worst", "O(n³)", "O(n²)"));
    }

    @Test
    void speedupDefaultsAtNTo1000() {
        Analysis a = doneBubbleSort();
        a.setSpeedupAtN(null);
        assertThat(assembler.toDto(a, List.of()).speedup().atN()).isEqualTo(1000);
    }

    @Test
    void serializesMismatchCaseFieldAndIsoTimestamps() throws Exception {
        Analysis a = doneBubbleSort();
        a.setLlmInsight(BUBBLE_INSIGHT);

        JsonNode json = mapper.valueToTree(assembler.toDto(a, List.of()));

        assertThat(json.get("mismatches").get(0).get("case").asText()).isEqualTo("best");
        assertThat(json.get("mismatches").get(0).has("caseName")).isFalse();
        assertThat(json.get("status").asText()).isEqualTo("DONE");
        assertThat(json.get("speedup").get("atN").asInt()).isEqualTo(1000);
        assertThat(json.get("createdAt").asText()).isEqualTo("2026-12-14T10:00:00Z");
        assertThat(json.has("timeCurve")).isTrue();
        assertThat(json.has("memoryCurve")).isTrue();
    }

    @Test
    void labelConvertsEnumNames() {
        assertThat(ResultAssembler.label("O_1")).isEqualTo("O(1)");
        assertThat(ResultAssembler.label("O_LOG_N")).isEqualTo("O(log n)");
        assertThat(ResultAssembler.label("o_n")).isEqualTo("O(n)");
        assertThat(ResultAssembler.label("O_N_LOG_N")).isEqualTo("O(n log n)");
        assertThat(ResultAssembler.label("O_N2")).isEqualTo("O(n²)");
        assertThat(ResultAssembler.label("O_N3")).isEqualTo("O(n³)");
        assertThat(ResultAssembler.label("O_2N")).isEqualTo("O(2ⁿ)");
        assertThat(ResultAssembler.label("O(n)")).isEqualTo("O(n)");
        assertThat(ResultAssembler.label(" ")).isNull();
        assertThat(ResultAssembler.label(null)).isNull();
    }

    static Analysis doneBubbleSort() {
        Analysis a = new Analysis("public class BubbleSort {}", "b".repeat(64), "10.0.0.1");
        ReflectionTestUtils.setField(a, "id", 7L);
        a.setClassName("BubbleSort");
        a.setParameterTypes("int[]");
        a.setStatus(AnalysisStatus.DONE);
        a.setMeasuredBest("O(n²)");
        a.setMeasuredAverage("O(n²)");
        a.setMeasuredWorst("O(n²)");
        a.setMeasuredSpace("O(1)");
        a.setConfidence(0.8);
        a.setUncertain(false);
        a.setVerified(true);
        a.setSpeedupFactor(100.3);
        a.setSpeedupAtN(1000);
        a.setCreatedAt(Instant.parse("2026-12-14T10:00:00Z"));
        a.setStartedAt(Instant.parse("2026-12-14T10:00:01Z"));
        a.setFinishedAt(Instant.parse("2026-12-14T10:01:00Z"));
        return a;
    }
}
