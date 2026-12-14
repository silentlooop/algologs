package com.algologs.dto;

import com.algologs.entity.AnalysisStatus;
import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * A live-progress message on {@code /topic/analyses/{id}}. Fields are flat and only those relevant to the
 * {@link Type} are present ({@code null}s are omitted from the JSON):
 *
 * <ul>
 *   <li>{@code STATUS} — {@code {type, jobId, status}}
 *   <li>{@code MEASUREMENT} — {@code {type, jobId, shape, n, timeMs, memoryBytes}}
 *   <li>{@code RESULT} — {@code {type, jobId, status, result}} where {@code result} is the full
 *       {@link AnalysisResultDto}
 *   <li>{@code ERROR} — {@code {type, jobId, status: "FAILED", errorCode, errorMessage}}
 * </ul>
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record ProgressEvent(
        Type type,
        Long jobId,
        AnalysisStatus status,
        String shape,
        Integer n,
        Double timeMs,
        Long memoryBytes,
        String errorCode,
        String errorMessage,
        AnalysisResultDto result) {

    public enum Type {
        STATUS,
        MEASUREMENT,
        RESULT,
        ERROR
    }

    public static ProgressEvent status(long jobId, AnalysisStatus status) {
        return new ProgressEvent(Type.STATUS, jobId, status, null, null, null, null, null, null, null);
    }

    public static ProgressEvent measurement(long jobId, String shape, int n, double timeMs, long memoryBytes) {
        return new ProgressEvent(Type.MEASUREMENT, jobId, null, shape, n, timeMs, memoryBytes, null, null, null);
    }

    public static ProgressEvent result(long jobId, AnalysisResultDto result) {
        return new ProgressEvent(Type.RESULT, jobId, result.status(), null, null, null, null, null, null, result);
    }

    public static ProgressEvent error(long jobId, String errorCode, String errorMessage) {
        return new ProgressEvent(
                Type.ERROR, jobId, AnalysisStatus.FAILED, null, null, null, null, errorCode, errorMessage, null);
    }
}
