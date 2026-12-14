package com.algologs.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.algologs.config.AnalysisProperties;
import com.algologs.dto.AnalysisResultDto;
import com.algologs.dto.AnalyzeRequest;
import com.algologs.dto.AnalyzeResponse;
import com.algologs.entity.Analysis;
import com.algologs.entity.AnalysisStatus;
import com.algologs.exception.AnalysisNotFoundException;
import com.algologs.exception.QueueFullException;
import com.algologs.exception.RateLimitExceededException;
import com.algologs.repository.AnalysisRepository;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.springframework.test.util.ReflectionTestUtils;

class AnalysisServiceTest {

    static final Instant NOW = Instant.parse("2026-12-14T12:00:00Z");
    static final String CODE = "public class A {\n  public static void solve(int[] a) {}\n}";

    AnalysisRepository repo = mock(AnalysisRepository.class);
    QueueService queue = mock(QueueService.class);
    RateLimiter rateLimiter = mock(RateLimiter.class);
    ResultAssembler assembler = mock(ResultAssembler.class);
    AnalysisService service;

    @BeforeEach
    void setUp() {
        AnalysisProperties props = mock(AnalysisProperties.class);
        when(props.resultCache()).thenReturn(new AnalysisProperties.ResultCache(Duration.ofDays(7)));
        service = new AnalysisService(repo, queue, rateLimiter, assembler, props, Clock.fixed(NOW, ZoneOffset.UTC));
        when(repo.findLatestDoneByCodeHashCreatedAfter(anyString(), any())).thenReturn(Optional.empty());
        when(repo.save(any())).thenAnswer(inv -> {
            Analysis a = inv.getArgument(0);
            ReflectionTestUtils.setField(a, "id", 17L);
            return a;
        });
    }

    @Test
    void newSubmissionIsSavedQueuedWithHintAndIpThenEnqueued() {
        AnalyzeResponse response = service.submit(new AnalyzeRequest(CODE, " Sorting "), "203.0.113.5");

        assertThat(response).isEqualTo(new AnalyzeResponse(17L, AnalysisStatus.QUEUED, "/topic/analyses/17"));
        ArgumentCaptor<Analysis> saved = ArgumentCaptor.forClass(Analysis.class);
        InOrder order = inOrder(rateLimiter, repo, queue);
        order.verify(rateLimiter).consume("203.0.113.5");
        order.verify(repo).save(saved.capture());
        order.verify(queue).enqueue(17L);

        Analysis a = saved.getValue();
        assertThat(a.getStatus()).isEqualTo(AnalysisStatus.QUEUED);
        assertThat(a.getCode()).isEqualTo(CODE);
        assertThat(a.getCodeHash()).isEqualTo(AnalysisService.codeHash(CODE)).hasSize(64);
        assertThat(a.getClientIp()).isEqualTo("203.0.113.5");
        assertThat(a.getAlgorithmTypeHint()).isEqualTo("Sorting");
    }

    @Test
    void autoDetectAndBlankHintsAreStoredAsNull() {
        ArgumentCaptor<Analysis> saved = ArgumentCaptor.forClass(Analysis.class);
        service.submit(new AnalyzeRequest(CODE, "Auto-detect"), "ip");
        service.submit(new AnalyzeRequest(CODE, "  "), "ip");
        verify(repo, org.mockito.Mockito.times(2)).save(saved.capture());
        assertThat(saved.getAllValues()).allSatisfy(a -> assertThat(a.getAlgorithmTypeHint()).isNull());
    }

    @Test
    void cacheHitReturnsExistingDoneJobWithoutQueueing() {
        Analysis done = mock(Analysis.class);
        when(done.getId()).thenReturn(5L);
        when(repo.findLatestDoneByCodeHashCreatedAfter(
                        AnalysisService.codeHash(CODE), NOW.minus(Duration.ofDays(7))))
                .thenReturn(Optional.of(done));

        AnalyzeResponse response = service.submit(new AnalyzeRequest(CODE, null), "ip");

        assertThat(response).isEqualTo(new AnalyzeResponse(5L, AnalysisStatus.DONE, "/topic/analyses/5"));
        verify(repo, never()).save(any());
        verify(queue, never()).enqueue(anyLong());
    }

    @Test
    void rateLimitIsCheckedBeforeAnythingElse() {
        doThrow(new RateLimitExceededException("no", 30)).when(rateLimiter).consume("ip");
        assertThatThrownBy(() -> service.submit(new AnalyzeRequest(CODE, null), "ip"))
                .isInstanceOf(RateLimitExceededException.class);
        verify(repo, never()).findLatestDoneByCodeHashCreatedAfter(anyString(), any());
        verify(repo, never()).save(any());
    }

    @Test
    void queueFullDeletesTheRowAndRethrows() {
        doThrow(new QueueFullException(200)).when(queue).enqueue(17L);
        assertThatThrownBy(() -> service.submit(new AnalyzeRequest(CODE, null), "ip"))
                .isInstanceOf(QueueFullException.class);
        ArgumentCaptor<Analysis> deleted = ArgumentCaptor.forClass(Analysis.class);
        verify(repo).delete(deleted.capture());
        assertThat(deleted.getValue().getId()).isEqualTo(17L);
    }

    @Test
    void codeHashIgnoresWhitespaceDifferences() {
        String reformatted = "  public   class A {\r\n\tpublic static void solve(int[] a) {}   }\n\n";
        assertThat(AnalysisService.codeHash(reformatted)).isEqualTo(AnalysisService.codeHash(CODE.replace("\n", " ")))
                .isEqualTo(AnalysisService.codeHash(CODE));
        assertThat(AnalysisService.codeHash(CODE)).isNotEqualTo(AnalysisService.codeHash(CODE.replace("A", "B")));
        assertThat(AnalysisService.codeHash("abc"))
                .isEqualTo("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad");
    }

    @Test
    void getResultMapsViaAssemblerOr404() {
        Analysis a = mock(Analysis.class);
        AnalysisResultDto dto = mock(AnalysisResultDto.class);
        when(repo.findById(3L)).thenReturn(Optional.of(a));
        when(assembler.toDto(a)).thenReturn(dto);
        assertThat(service.getResult(3L)).isSameAs(dto);

        when(repo.findById(4L)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.getResult(4L)).isInstanceOf(AnalysisNotFoundException.class);
    }

    @Test
    void enqueueFailureOfAnyKindDoesNotLeaveAnOrphanRow() {
        doThrow(new IllegalStateException("redis down")).when(queue).enqueue(eq(17L));
        assertThatThrownBy(() -> service.submit(new AnalyzeRequest(CODE, null), "ip"))
                .isInstanceOf(IllegalStateException.class);
        verify(repo).delete(any(Analysis.class));
    }
}
