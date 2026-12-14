package com.algologs.dto;

import com.algologs.entity.AnalysisStatus;

/**
 * {@code 202} body of {@code POST /api/analyses}.
 *
 * @param jobId the analysis id (an existing one on a result-cache hit)
 * @param status {@code QUEUED} for a new job, {@code DONE} on a result-cache hit
 * @param topic STOMP topic with live progress, {@code /topic/analyses/{jobId}}
 */
public record AnalyzeResponse(Long jobId, AnalysisStatus status, String topic) {

    public static String topicFor(long jobId) {
        return "/topic/analyses/" + jobId;
    }

    public static AnalyzeResponse of(long jobId, AnalysisStatus status) {
        return new AnalyzeResponse(jobId, status, topicFor(jobId));
    }
}
