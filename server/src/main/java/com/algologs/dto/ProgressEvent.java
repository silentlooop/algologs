package com.algologs.dto;

import com.algologs.entity.AnalysisStatus;
import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.UUID;

/**
 * A live-progress message on {@code /topic/analyses/{publicId}}. Fields are flat and only those relevant to the
 * {@link Type} are present ({@code null}s are omitted from the JSON):
 *
 * <ul>
 *   <li>{@code STATUS} — {@code {type, publicId, status}}
 *   <li>{@code MEASUREMENT} — {@code {type, publicId, shape, n, timeMs, memoryBytes}}
 *   <li>{@code RESULT} — {@code {type, publicId, status, result}} where {@code result} is the full
 *       {@link AnalysisResultDto}
 *   <li>{@code ERROR} — {@code {type, publicId, status: "FAILED", errorCode, errorMessage}}
 * </ul>
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record ProgressEvent(
        Type type,
        UUID publicId,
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

    public static ProgressEvent status(UUID publicId, AnalysisStatus status) {
        return new ProgressEvent(Type.STATUS, publicId, status, null, null, null, null, null, null, null);
    }

    public static ProgressEvent measurement(UUID publicId, String shape, int n, double timeMs, long memoryBytes) {
        return new ProgressEvent(Type.MEASUREMENT, publicId, null, shape, n, timeMs, memoryBytes, null, null, null);
    }

    public static ProgressEvent result(UUID publicId, AnalysisResultDto result) {
        return new ProgressEvent(Type.RESULT, publicId, result.status(), null, null, null, null, null, null, result);
    }

    public static ProgressEvent error(UUID publicId, String errorCode, String errorMessage) {
        return new ProgressEvent(
                Type.ERROR, publicId, AnalysisStatus.FAILED, null, null, null, null, errorCode, errorMessage, null);
    }
}
