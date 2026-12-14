package com.algologs.dto;

import com.algologs.entity.AnalysisStatus;
import java.time.Instant;
import java.util.List;

/**
 * Full result of an analysis, returned by {@code GET /api/analyses/{id}} for any status and pushed as the
 * WebSocket {@code RESULT} event. Built by {@code ResultAssembler}.
 *
 * <p>LLM-derived fields ({@code algorithmName}, {@code category}, {@code expected}, {@code optimized},
 * {@code hint}) are {@code null} when {@code llmAvailable} is false. {@code measured} is always the primary
 * answer. {@code mismatches} and the curves are never {@code null}.
 */
public record AnalysisResultDto(
        Long jobId,
        AnalysisStatus status,
        String errorCode,
        String errorMessage,
        String algorithmName,
        String category,
        ComplexitySummary measured,
        ComplexitySummary expected,
        ComplexitySummary optimized,
        Double confidence,
        boolean uncertain,
        boolean llmAvailable,
        Boolean verified,
        List<Mismatch> mismatches,
        String hint,
        Speedup speedup,
        List<DataPoint> timeCurve,
        List<DataPoint> memoryCurve,
        Instant createdAt,
        Instant finishedAt) {}
