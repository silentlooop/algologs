package com.algologs.service;

import com.algologs.dto.AnalysisResultDto;
import com.algologs.dto.ComplexitySummary;
import com.algologs.dto.DataPoint;
import com.algologs.dto.Mismatch;
import com.algologs.dto.Speedup;
import com.algologs.entity.Analysis;
import com.algologs.entity.Measurement;
import com.algologs.repository.MeasurementRepository;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.function.ToDoubleFunction;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * Maps {@link Analysis} + its {@link Measurement}s to the API's {@link AnalysisResultDto}.
 *
 * <p>The stored {@code llm_insight} JSON (a serialized {@code LlmInsight}) is read leniently as a tree, so
 * this class does not depend on the LLM records: complexity values may be enum names ({@code "O_N2"}) or
 * display strings ({@code "O(n²)"}); both are returned in display form. Malformed or missing JSON yields
 * {@code llmAvailable = false}.
 */
@Service
public class ResultAssembler {

    private static final Logger log = LoggerFactory.getLogger(ResultAssembler.class);

    /** Speedup is always reported at n = 1,000 (spec); used if the row has a factor but no n. */
    static final int DEFAULT_SPEEDUP_AT_N = 1000;

    /** LLM / {@code Complexity} enum names → display labels (same as {@code Complexity.display()}). */
    private static final Map<String, String> LABELS = Map.of(
            "O_1", "O(1)",
            "O_LOG_N", "O(log n)",
            "O_N", "O(n)",
            "O_N_LOG_N", "O(n log n)",
            "O_N2", "O(n²)",
            "O_N3", "O(n³)",
            "O_2N", "O(2ⁿ)");

    private static final List<String> SHAPE_ORDER = List.of("SORTED", "RANDOM", "REVERSED");

    private final MeasurementRepository measurements;
    private final ObjectMapper objectMapper;

    public ResultAssembler(MeasurementRepository measurements, ObjectMapper objectMapper) {
        this.measurements = measurements;
        this.objectMapper = objectMapper;
    }

    /** Loads the analysis' measurements and assembles the DTO. */
    public AnalysisResultDto toDto(Analysis analysis) {
        List<Measurement> rows = analysis.getId() == null
                ? List.of()
                : measurements.findByAnalysisIdOrderByShapeAndN(analysis.getId());
        return toDto(analysis, rows);
    }

    /** Assembles the DTO from an analysis and its measurements (no database access). */
    public AnalysisResultDto toDto(Analysis analysis, List<Measurement> rows) {
        ComplexitySummary measured = summary(
                analysis.getMeasuredBest(),
                analysis.getMeasuredAverage(),
                analysis.getMeasuredWorst(),
                analysis.getMeasuredSpace());

        JsonNode insight = parseInsight(analysis);
        boolean llmAvailable = insight != null;

        String algorithmName = null;
        String category = null;
        String hint = null;
        ComplexitySummary expected = null;
        ComplexitySummary optimized = null;
        if (llmAvailable) {
            algorithmName = text(insight, "algorithmName");
            category = text(insight, "category");
            hint = text(insight, "hint");
            expected = complexitySet(insight.get("expected"));
            optimized = complexitySet(insight.get("optimized"));
        }

        List<Mismatch> mismatches = llmAvailable ? mismatches(measured, expected) : List.of();

        Speedup speedup = analysis.getSpeedupFactor() == null
                ? null
                : new Speedup(
                        analysis.getSpeedupFactor(),
                        analysis.getSpeedupAtN() != null ? analysis.getSpeedupAtN() : DEFAULT_SPEEDUP_AT_N);

        List<Measurement> sorted = rows.stream()
                .sorted(Comparator.comparingInt((Measurement m) -> shapeRank(m.getShape()))
                        .thenComparing(Measurement::getShape)
                        .thenComparingInt(Measurement::getN))
                .toList();

        return new AnalysisResultDto(
                analysis.getId(),
                analysis.getStatus(),
                analysis.getErrorCode(),
                analysis.getErrorMessage(),
                algorithmName,
                category,
                measured,
                expected,
                optimized,
                analysis.getConfidence(),
                Boolean.TRUE.equals(analysis.getUncertain()),
                llmAvailable,
                llmAvailable ? analysis.getVerified() : null,
                mismatches,
                hint,
                speedup,
                curve(sorted, Measurement::getTimeMs),
                curve(sorted, m -> (double) m.getMemoryBytes()),
                analysis.getCreatedAt(),
                analysis.getFinishedAt());
    }

    /** Display label for an enum name ({@code "O_N2"} → {@code "O(n²)"}); other values are returned trimmed. */
    static String label(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        String trimmed = value.trim();
        return LABELS.getOrDefault(trimmed.toUpperCase(Locale.ROOT), trimmed);
    }

    /**
     * Every case (best, average, worst, space) where both measured and expected are known and differ.
     * The classifier's "too slow to measure" result is treated as consistent with an expected O(n³) or O(2ⁿ).
     */
    static List<Mismatch> mismatches(ComplexitySummary measured, ComplexitySummary expected) {
        if (measured == null || expected == null) {
            return List.of();
        }
        List<Mismatch> out = new ArrayList<>(4);
        addIfMismatch(out, "best", measured.best(), expected.best());
        addIfMismatch(out, "average", measured.average(), expected.average());
        addIfMismatch(out, "worst", measured.worst(), expected.worst());
        addIfMismatch(out, "space", measured.space(), expected.space());
        return List.copyOf(out);
    }

    private static void addIfMismatch(List<Mismatch> out, String caseName, String measured, String expected) {
        if (measured == null || expected == null || Objects.equals(measured, expected)) {
            return;
        }
        boolean tooSlow = !LABELS.containsValue(measured);
        if (tooSlow && (expected.equals(LABELS.get("O_N3")) || expected.equals(LABELS.get("O_2N")))) {
            return;
        }
        out.add(new Mismatch(caseName, measured, expected));
    }

    private JsonNode parseInsight(Analysis analysis) {
        String json = analysis.getLlmInsight();
        if (json == null || json.isBlank()) {
            return null;
        }
        try {
            JsonNode node = objectMapper.readTree(json);
            return node != null && node.isObject() ? node : null;
        } catch (JsonProcessingException e) {
            log.warn("Analysis {} has unreadable llm_insight JSON; treating LLM as unavailable", analysis.getId(), e);
            return null;
        }
    }

    private static ComplexitySummary complexitySet(JsonNode node) {
        if (node == null || !node.isObject()) {
            return null;
        }
        return summary(
                label(text(node, "best")),
                label(text(node, "average")),
                label(text(node, "worst")),
                label(text(node, "space")));
    }

    private static ComplexitySummary summary(String best, String average, String worst, String space) {
        if (best == null && average == null && worst == null && space == null) {
            return null;
        }
        return new ComplexitySummary(best, average, worst, space);
    }

    private static String text(JsonNode node, String field) {
        JsonNode value = node.get(field);
        return value == null || value.isNull() ? null : value.asText();
    }

    private static List<DataPoint> curve(List<Measurement> rows, ToDoubleFunction<Measurement> value) {
        return rows.stream()
                .map(m -> new DataPoint(m.getShape(), m.getN(), value.applyAsDouble(m)))
                .toList();
    }

    private static int shapeRank(String shape) {
        int i = SHAPE_ORDER.indexOf(shape);
        return i < 0 ? SHAPE_ORDER.size() : i;
    }
}
