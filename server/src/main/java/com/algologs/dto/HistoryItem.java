package com.algologs.dto;

import com.algologs.entity.AnalysisStatus;
import java.time.Instant;
import java.util.UUID;

/** One row of {@code GET /api/me/analyses}; the LLM fields and {@code measured} may be null. */
public record HistoryItem(
        UUID publicId,
        String algorithmName,
        String category,
        ComplexitySummary measured,
        AnalysisStatus status,
        Instant createdAt) {}
