package com.algologs.service;

import com.algologs.config.AnalysisProperties;
import com.algologs.dto.AnalysisResultDto;
import com.algologs.dto.AnalyzeRequest;
import com.algologs.dto.AnalyzeResponse;
import com.algologs.entity.Analysis;
import com.algologs.entity.AnalysisStatus;
import com.algologs.exception.AnalysisNotFoundException;
import com.algologs.repository.AnalysisRepository;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Duration;
import java.util.HexFormat;
import java.util.Optional;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

/** Submitting analyses (rate limit → result cache → persist QUEUED → enqueue) and reading results. */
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
     * @throws com.algologs.exception.RateLimitExceededException over the per-IP limit
     * @throws com.algologs.exception.QueueFullException when the queue is full (the row is not kept)
     */
    public AnalyzeResponse submit(AnalyzeRequest request, String clientIp) {
        rateLimiter.consume(clientIp);

        String hash = codeHash(request.code());
        Optional<Analysis> cached =
                analyses.findLatestDoneByCodeHashCreatedAfter(hash, clock.instant().minus(cacheTtl));
        if (cached.isPresent()) {
            log.info("Result cache hit: returning analysis {}", cached.get().getId());
            return AnalyzeResponse.of(cached.get().getId(), AnalysisStatus.DONE);
        }

        Analysis analysis = new Analysis(request.code(), hash, clientIp);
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
        return AnalyzeResponse.of(analysis.getId(), AnalysisStatus.QUEUED);
    }

    /** The full result in any status (polling fallback). */
    public AnalysisResultDto getResult(long id) {
        return analyses.findById(id).map(assembler::toDto).orElseThrow(() -> new AnalysisNotFoundException(id));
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
