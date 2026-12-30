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
import com.algologs.exception.AnalysisBusyException;
import com.algologs.exception.AnalysisNotFoundException;
import com.algologs.exception.QueueFullException;
import com.algologs.exception.RateLimitExceededException;
import com.algologs.repository.AnalysisRepository;
import com.algologs.service.AnalysisService.Caller;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.springframework.test.util.ReflectionTestUtils;

class AnalysisServiceTest {

    static final Instant NOW = Instant.parse("2026-12-14T12:00:00Z");
    static final String CODE = "public class A {\n  public static void solve(int[] a) {}\n}";

    static final Caller CALLER = new Caller(null, "c", "ip");
    static final UUID ID = UUID.fromString("00000000-0000-0000-0000-000000000005");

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
        when(repo.findLatestDoneByCodeHashCreatedAfter(anyString(), any(), any())).thenReturn(Optional.empty());
        when(repo.save(any())).thenAnswer(inv -> {
            Analysis a = inv.getArgument(0);
            ReflectionTestUtils.setField(a, "id", 17L);
            return a;
        });
    }

    @Test
    void newSubmissionIsSavedQueuedWithHintAndIpThenEnqueued() {
        AnalyzeResponse response = service.submit(
                new AnalyzeRequest(CODE, " Sorting "), new Caller(null, "client-1", "203.0.113.5")).response();

        ArgumentCaptor<Analysis> saved = ArgumentCaptor.forClass(Analysis.class);
        InOrder order = inOrder(rateLimiter, repo, queue);
        order.verify(rateLimiter).consume(null, "client-1", "203.0.113.5");
        order.verify(repo).save(saved.capture());
        order.verify(queue).enqueue(17L);

        Analysis a = saved.getValue();
        assertThat(response).isEqualTo(AnalyzeResponse.of(a.getPublicId(), AnalysisStatus.QUEUED));
        assertThat(a.getClientId()).isEqualTo("client-1");
        assertThat(a.getStatus()).isEqualTo(AnalysisStatus.QUEUED);
        assertThat(a.getCode()).isEqualTo(CODE);
        assertThat(a.getCodeHash()).isEqualTo(AnalysisService.codeHash(CODE)).hasSize(64);
        assertThat(a.getClientIp()).isEqualTo("203.0.113.5");
        assertThat(a.getAlgorithmTypeHint()).isEqualTo("Sorting");
    }

    @Test
    void autoDetectAndBlankHintsAreStoredAsNull() {
        ArgumentCaptor<Analysis> saved = ArgumentCaptor.forClass(Analysis.class);
        service.submit(new AnalyzeRequest(CODE, "Auto-detect"), CALLER);
        service.submit(new AnalyzeRequest(CODE, "  "), CALLER);
        verify(repo, org.mockito.Mockito.times(2)).save(saved.capture());
        assertThat(saved.getAllValues()).allSatisfy(a -> assertThat(a.getAlgorithmTypeHint()).isNull());
    }

    @Test
    void cacheHitReturnsExistingDoneJobWithoutQueueing() {
        Analysis done = mock(Analysis.class);
        when(done.getPublicId()).thenReturn(ID);
        when(repo.findLatestDoneByCodeHashCreatedAfter(
                        AnalysisService.codeHash(CODE), null, NOW.minus(Duration.ofDays(7))))
                .thenReturn(Optional.of(done));

        AnalyzeResponse response = service.submit(new AnalyzeRequest(CODE, null), CALLER).response();

        assertThat(response).isEqualTo(AnalyzeResponse.of(ID, AnalysisStatus.DONE));
        verify(repo, never()).save(any());
        verify(queue, never()).enqueue(anyLong());
    }

    @Test
    void rateLimitIsCheckedBeforeAnythingElse() {
        doThrow(new RateLimitExceededException("no", 30)).when(rateLimiter).consume(null, "c", "ip");
        assertThatThrownBy(() -> service.submit(new AnalyzeRequest(CODE, null), CALLER))
                .isInstanceOf(RateLimitExceededException.class);
        verify(repo, never()).findLatestDoneByCodeHashCreatedAfter(anyString(), any(), any());
        verify(repo, never()).save(any());
    }

    @Test
    void queueFullDeletesTheRowAndRethrows() {
        doThrow(new QueueFullException(200)).when(queue).enqueue(17L);
        assertThatThrownBy(() -> service.submit(new AnalyzeRequest(CODE, null), CALLER))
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
        when(repo.findByPublicId(ID)).thenReturn(Optional.of(a));
        when(assembler.toDto(a)).thenReturn(dto);
        assertThat(service.getResult(ID)).isSameAs(dto);

        when(repo.findByPublicId(ID)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.getResult(ID)).isInstanceOf(AnalysisNotFoundException.class);
    }

    @Test
    void onlyTheOwnerCanDeleteAndOnlyWhenFinished() {
        Analysis a = mock(Analysis.class);
        when(a.getUserId()).thenReturn(1L);
        when(a.getStatus()).thenReturn(AnalysisStatus.RUNNING);
        when(repo.findByPublicId(ID)).thenReturn(Optional.of(a));

        assertThatThrownBy(() -> service.delete(2L, ID)).isInstanceOf(AnalysisNotFoundException.class);
        assertThatThrownBy(() -> service.delete(1L, ID)).isInstanceOf(AnalysisBusyException.class);
        verify(repo, never()).delete(any());

        when(a.getStatus()).thenReturn(AnalysisStatus.DONE);
        service.delete(1L, ID);
        verify(repo).delete(a);
    }

    @Test
    void enqueueFailureOfAnyKindDoesNotLeaveAnOrphanRow() {
        doThrow(new IllegalStateException("redis down")).when(queue).enqueue(eq(17L));
        assertThatThrownBy(() -> service.submit(new AnalyzeRequest(CODE, null), CALLER))
                .isInstanceOf(IllegalStateException.class);
        verify(repo).delete(any(Analysis.class));
    }
}
