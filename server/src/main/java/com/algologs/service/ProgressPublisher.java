package com.algologs.service;

import com.algologs.dto.AnalysisResultDto;
import com.algologs.dto.AnalyzeResponse;
import com.algologs.dto.ProgressEvent;
import com.algologs.entity.AnalysisStatus;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.stereotype.Service;

/**
 * Pushes {@link ProgressEvent}s to {@code /topic/analyses/{id}}. Called by the worker. Publishing is
 * best-effort: a failure is logged and never breaks the job (clients also poll {@code GET /api/analyses/{id}}).
 */
@Service
public class ProgressPublisher {

    private static final Logger log = LoggerFactory.getLogger(ProgressPublisher.class);

    private final SimpMessagingTemplate messaging;

    public ProgressPublisher(SimpMessagingTemplate messaging) {
        this.messaging = messaging;
    }

    /** {@code STATUS}, e.g. when the worker picks the job up ({@code RUNNING}). */
    public void publishStatus(long jobId, AnalysisStatus status) {
        publish(ProgressEvent.status(jobId, status));
    }

    /** {@code MEASUREMENT}: one measured size of one shape, sent live as the harness reports it. */
    public void publishMeasurement(long jobId, String shape, int n, double timeMs, long memoryBytes) {
        publish(ProgressEvent.measurement(jobId, shape, n, timeMs, memoryBytes));
    }

    /** {@code RESULT}: the final {@link AnalysisResultDto} (normally status {@code DONE}). */
    public void publishResult(AnalysisResultDto result) {
        publish(ProgressEvent.result(result.jobId(), result));
    }

    /** {@code ERROR}: the job {@code FAILED} with an error code (e.g. {@code COMPILE_ERROR}). */
    public void publishError(long jobId, String errorCode, String errorMessage) {
        publish(ProgressEvent.error(jobId, errorCode, errorMessage));
    }

    private void publish(ProgressEvent event) {
        try {
            messaging.convertAndSend(AnalyzeResponse.topicFor(event.jobId()), event);
        } catch (RuntimeException e) {
            log.warn("Could not publish {} for analysis {}", event.type(), event.jobId(), e);
        }
    }
}
