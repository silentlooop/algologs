package com.algologs.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.algologs.TestProperties;
import com.algologs.config.AnalysisProperties;
import com.algologs.entity.Analysis;
import com.algologs.entity.AnalysisStatus;
import com.algologs.repository.AnalysisRepository;
import com.algologs.repository.MeasurementRepository;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

class StuckJobRecoveryTest {

    private static final Instant NOW = Instant.parse("2026-12-14T10:00:00Z");

    private final AnalysisRepository analyses = mock(AnalysisRepository.class);
    private final MeasurementRepository measurements = mock(MeasurementRepository.class);
    private final QueueService queue = mock(QueueService.class);
    private final ProgressPublisher publisher = mock(ProgressPublisher.class);
    private StuckJobRecovery recovery;

    @BeforeEach
    void setUp() {
        AnalysisProperties props = TestProperties.fast(1024, Duration.ofMillis(300), Duration.ofSeconds(90));
        recovery = new StuckJobRecovery(analyses, measurements, queue, publisher, props, Clock.fixed(NOW, ZoneOffset.UTC));
        when(analyses.save(any(Analysis.class))).thenAnswer(inv -> inv.getArgument(0));
    }

    private static Analysis running(long id, int retries) {
        Analysis a = new Analysis("code", "h".repeat(64), "1.2.3.4");
        ReflectionTestUtils.setField(a, "id", id);
        a.setStatus(AnalysisStatus.RUNNING);
        a.setStartedAt(NOW.minus(Duration.ofMinutes(10)));
        a.setRetryCount(retries);
        return a;
    }

    @Test
    void queriesJobsRunningLongerThanStaleAfter() {
        when(analyses.findRunningStartedBefore(any())).thenReturn(List.of());
        assertThat(recovery.recover()).isZero();
        verify(analyses).findRunningStartedBefore(NOW.minus(Duration.ofMinutes(3)));
    }

    @Test
    void requeuesStuckJobAndCountsTheRetry() {
        Analysis stuck = running(5, 1);
        when(analyses.findRunningStartedBefore(any())).thenReturn(List.of(stuck));

        assertThat(recovery.recover()).isEqualTo(1);

        assertThat(stuck.getStatus()).isEqualTo(AnalysisStatus.QUEUED);
        assertThat(stuck.getRetryCount()).isEqualTo(2);
        assertThat(stuck.getStartedAt()).isNull();
        verify(measurements).deleteByAnalysisId(5L);
        verify(queue).requeue(5L);
        verify(publisher, never()).publishError(any(), any(), any());
    }

    @Test
    void failsJobAfterMaxRetries() {
        Analysis stuck = running(6, 2);
        when(analyses.findRunningStartedBefore(any())).thenReturn(List.of(stuck));

        recovery.recover();

        assertThat(stuck.getStatus()).isEqualTo(AnalysisStatus.FAILED);
        assertThat(stuck.getErrorCode()).isEqualTo("TIMEOUT");
        assertThat(stuck.getFinishedAt()).isEqualTo(NOW);
        verify(queue, never()).requeue(6L);
        verify(publisher).publishError(stuck.getPublicId(), "TIMEOUT", StuckJobRecovery.GAVE_UP_MESSAGE);
    }

    @Test
    void oneFailingJobDoesNotStopTheOthers() {
        Analysis a = running(7, 0);
        Analysis b = running(8, 0);
        when(analyses.findRunningStartedBefore(any())).thenReturn(List.of(a, b));
        org.mockito.Mockito.doThrow(new RuntimeException("redis down")).when(queue).requeue(7L);

        recovery.recover();

        verify(queue).requeue(8L);
        assertThat(b.getStatus()).isEqualTo(AnalysisStatus.QUEUED);
    }

    @Test
    void scheduledRunDoesNothingWhenTheWorkerIsDisabled() {
        recovery.scheduled(); // TestProperties: worker disabled
        verify(analyses, never()).findRunningStartedBefore(any());
    }
}
