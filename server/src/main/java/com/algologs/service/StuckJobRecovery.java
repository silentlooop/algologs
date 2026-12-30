package com.algologs.service;

import com.algologs.config.AnalysisProperties;
import com.algologs.entity.Analysis;
import com.algologs.entity.AnalysisStatus;
import com.algologs.repository.AnalysisRepository;
import com.algologs.repository.MeasurementRepository;
import com.algologs.worker.ErrorCode;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

/**
 * Recovers jobs left {@code RUNNING} by a crashed or killed worker: every 2 min, jobs that have been
 * {@code RUNNING} for more than 3 min (far beyond the 90 s job budget) go back to {@code QUEUED} and onto
 * the queue. After {@code maxRetries} (2) recoveries a job is {@code FAILED} with {@code TIMEOUT}
 * instead. Disabled together with the worker ({@code algologs.worker.enabled=false}).
 */
@Service
public class StuckJobRecovery {

    private static final Logger log = LoggerFactory.getLogger(StuckJobRecovery.class);

    static final String GAVE_UP_MESSAGE =
            "The analysis was interrupted repeatedly and could not be completed. Please try again later.";

    private final AnalysisRepository analyses;
    private final MeasurementRepository measurements;
    private final QueueService queue;
    private final ProgressPublisher publisher;
    private final Clock clock;
    private final boolean enabled;
    private final Duration staleAfter;
    private final int maxRetries;

    @Autowired
    public StuckJobRecovery(
            AnalysisRepository analyses,
            MeasurementRepository measurements,
            QueueService queue,
            ProgressPublisher publisher,
            AnalysisProperties properties) {
        this(analyses, measurements, queue, publisher, properties, Clock.systemUTC());
    }

    StuckJobRecovery(
            AnalysisRepository analyses,
            MeasurementRepository measurements,
            QueueService queue,
            ProgressPublisher publisher,
            AnalysisProperties properties,
            Clock clock) {
        this.analyses = analyses;
        this.measurements = measurements;
        this.queue = queue;
        this.publisher = publisher;
        this.clock = clock;
        this.enabled = properties.worker().enabled();
        this.staleAfter = properties.stuckJobRecovery().staleAfter();
        this.maxRetries = properties.stuckJobRecovery().maxRetries();
    }

    @Scheduled(
            initialDelayString = "${algologs.stuck-job-recovery.interval}",
            fixedDelayString = "${algologs.stuck-job-recovery.interval}")
    void scheduled() {
        if (!enabled) {
            return;
        }
        try {
            recover();
        } catch (RuntimeException e) {
            log.warn("Stuck-job recovery failed: {}", e.toString());
        }
    }

    /**
     * One recovery pass.
     *
     * @return the number of stuck jobs found (requeued or failed)
     */
    public int recover() {
        Instant cutoff = clock.instant().minus(staleAfter);
        List<Analysis> stuck = analyses.findRunningStartedBefore(cutoff);
        for (Analysis job : stuck) {
            try {
                if (job.getRetryCount() >= maxRetries) {
                    giveUp(job);
                } else {
                    requeue(job);
                }
            } catch (RuntimeException e) {
                log.warn("Could not recover analysis {}: {}", job.getId(), e.toString());
            }
        }
        return stuck.size();
    }

    private void requeue(Analysis job) {
        job.setRetryCount(job.getRetryCount() + 1);
        job.setStatus(AnalysisStatus.QUEUED);
        job.setStartedAt(null);
        analyses.save(job);
        measurements.deleteByAnalysisId(job.getId());
        queue.requeue(job.getId());
        log.warn("Requeued stuck analysis {} (retry {}/{})", job.getId(), job.getRetryCount(), maxRetries);
    }

    private void giveUp(Analysis job) {
        job.setStatus(AnalysisStatus.FAILED);
        job.setErrorCode(ErrorCode.TIMEOUT.name());
        job.setErrorMessage(GAVE_UP_MESSAGE);
        job.setFinishedAt(clock.instant());
        analyses.save(job);
        publisher.publishError(job.getPublicId(), ErrorCode.TIMEOUT.name(), GAVE_UP_MESSAGE);
        log.warn("Analysis {} stuck after {} retries; marked FAILED", job.getId(), job.getRetryCount());
    }
}
