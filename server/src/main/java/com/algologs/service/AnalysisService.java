package com.algologs.service;

import com.algologs.config.AnalysisProperties;
import com.algologs.dto.AnalysisResultDto;
import com.algologs.dto.AnalyzeRequest;
import com.algologs.dto.AnalyzeResponse;
import com.algologs.dto.HistoryItem;
import com.algologs.entity.Analysis;
import com.algologs.entity.AnalysisStatus;
import com.algologs.exception.AnalysisBusyException;
import com.algologs.exception.AnalysisNotFoundException;
import com.algologs.repository.AnalysisRepository;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Duration;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;

/** Submitting analyses (rate limit → result cache → persist QUEUED → enqueue), results and history. */
@Service
public class AnalysisService {

    private static final Logger log = LoggerFactory.getLogger(AnalysisService.class);
    private static final Pattern WHITESPACE = Pattern.compile("\\s+");

    private final AnalysisRepository analyses;
    private final QueueService queue;
    private final RateLimiter rateLimiter;
    private final ResultAssembler assembler;
    private final Duration cacheTtl;
    private final Clock clock;

    /** Who is submitting: a signed-in user, or an anonymous client cookie; plus the IP. */
    public record Caller(Long userId, String clientId, String ip) {}

    /** The response body and the submissions left ({@code -1} if unknown). */
    public record Submission(AnalyzeResponse response, long remaining) {}

    @Autowired
    public AnalysisService(
            AnalysisRepository analyses,
            QueueService queue,
            RateLimiter rateLimiter,
            ResultAssembler assembler,
            AnalysisProperties properties) {
        this(analyses, queue, rateLimiter, assembler, properties, Clock.systemUTC());
    }

    AnalysisService(
            AnalysisRepository analyses,
            QueueService queue,
            RateLimiter rateLimiter,
            ResultAssembler assembler,
            AnalysisProperties properties,
            Clock clock) {
        this.analyses = analyses;
        this.queue = queue;
        this.rateLimiter = rateLimiter;
        this.assembler = assembler;
        this.cacheTtl = properties.resultCache().ttl();
        this.clock = clock;
    }

    /**
     * Accepts a new analysis. If the same (whitespace-normalized) code finished {@code DONE} within the
     * result-cache TTL, that job's id is returned with status {@code DONE} and nothing is queued.
     *
     * @throws com.algologs.exception.RateLimitExceededException over a rate limit
     * @throws com.algologs.exception.QueueFullException when the queue is full (the row is not kept)
     */
    public Submission submit(AnalyzeRequest request, Caller caller) {
        long remaining = rateLimiter.consume(caller.userId(), caller.clientId(), caller.ip());

        String hash = codeHash(request.code());
        Optional<Analysis> cached = analyses.findLatestDoneByCodeHashCreatedAfter(
                hash, caller.userId(), clock.instant().minus(cacheTtl));
        if (cached.isPresent()) {
            log.info("Result cache hit: returning analysis {}", cached.get().getId());
            return new Submission(
                    AnalyzeResponse.of(cached.get().getPublicId(), AnalysisStatus.DONE), remaining);
        }

        Analysis analysis = new Analysis(request.code(), hash, caller.ip());
        analysis.setOwner(caller.userId(), caller.clientId());
        analysis.setAlgorithmTypeHint(normalizeHint(request.algorithmTypeHint()));
        analysis = analyses.save(analysis); // committed before enqueue so the worker always finds the row

        try {
            queue.enqueue(analysis.getId());
        } catch (RuntimeException e) {
            // Never leave a QUEUED row that is not on the queue: nothing would ever pick it up.
            analyses.delete(analysis);
            throw e;
        }
        log.info("Queued analysis {}", analysis.getId());
        return new Submission(AnalyzeResponse.of(analysis.getPublicId(), AnalysisStatus.QUEUED), remaining);
    }

    /** The full result in any status (polling fallback). Public: anyone with the link may read it. */
    public AnalysisResultDto getResult(UUID publicId) {
        return analyses.findByPublicId(publicId)
                .map(assembler::toDto)
                .orElseThrow(() -> new AnalysisNotFoundException(publicId));
    }

    /** The user's analyses, newest first. */
    public Page<HistoryItem> history(long userId, Pageable page) {
        return analyses.findByUserIdOrderByCreatedAtDescIdDesc(userId, page).map(analysis -> {
            AnalysisResultDto dto = assembler.toDto(analysis, List.of());
            return new HistoryItem(dto.publicId(), dto.algorithmName(), dto.category(), dto.measured(),
                    dto.status(), dto.createdAt());
        });
    }

    /** Deletes one of the user's finished analyses; anyone else's is reported as not found. */
    public void delete(long userId, UUID publicId) {
        Analysis analysis = analyses.findByPublicId(publicId)
                .filter(a -> Long.valueOf(userId).equals(a.getUserId()))
                .orElseThrow(() -> new AnalysisNotFoundException(publicId));
        if (analysis.getStatus() == AnalysisStatus.QUEUED || analysis.getStatus() == AnalysisStatus.RUNNING) {
            throw new AnalysisBusyException();
        }
        analyses.delete(analysis); // measurements cascade
    }

    /** SHA-256 (lowercase hex) of the code with every whitespace run collapsed to one space and trimmed. */
    public static String codeHash(String code) {
        String normalized = WHITESPACE.matcher(code.strip()).replaceAll(" ");
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(normalized.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 not available", e);
        }
    }

    private static String normalizeHint(String hint) {
        if (hint == null || hint.isBlank() || hint.strip().equalsIgnoreCase("Auto-detect")) {
            return null;
        }
        return hint.strip();
    }
}
