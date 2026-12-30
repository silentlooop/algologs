package com.algologs.dto;

import com.algologs.entity.AnalysisStatus;
import java.util.UUID;

/**
 * {@code 202} body of {@code POST /api/analyses}.
 *
 * @param publicId the analysis id (an existing one on a result-cache hit)
 * @param status {@code QUEUED} for a new job, {@code DONE} on a result-cache hit
 * @param topic STOMP topic with live progress, {@code /topic/analyses/{publicId}}
 */
public record AnalyzeResponse(UUID publicId, AnalysisStatus status, String topic) {

    public static String topicFor(UUID publicId) {
        return "/topic/analyses/" + publicId;
    }

    public static AnalyzeResponse of(UUID publicId, AnalysisStatus status) {
        return new AnalyzeResponse(publicId, status, topicFor(publicId));
    }
}
