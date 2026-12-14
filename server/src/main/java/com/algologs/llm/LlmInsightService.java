package com.algologs.llm;

import com.algologs.config.AnalysisProperties;
import com.algologs.config.AsyncConfig;
import java.time.Duration;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;

/**
 * Runs the single LLM call in parallel with measurement. Start it when measurement begins and join
 * once measurement finishes:
 *
 * <pre>{@code
 * CompletableFuture<Optional<LlmInsight>> llm = llmInsightService.analyzeAsync(code, params, hint);
 * ... measure ...
 * Optional<LlmInsight> insight = llm.join(); // empty => llmAvailable = false
 * }</pre>
 *
 * <p>The returned future never completes exceptionally: on timeout (20 s), any error, a rejected
 * submission, an incomplete response, or when no {@link LlmClient} is configured, it completes with
 * {@link Optional#empty()}. The LLM is never a single point of failure.
 */
@Service
public class LlmInsightService {

    private static final Logger log = LoggerFactory.getLogger(LlmInsightService.class);

    private final LlmClient client; // null when no API key is configured
    private final Executor executor;
    private final Duration timeout;

    @Autowired
    public LlmInsightService(
            ObjectProvider<LlmClient> client,
            @Qualifier(AsyncConfig.LLM_EXECUTOR) Executor executor,
            AnalysisProperties properties) {
        this(client.getIfAvailable(), executor, properties.llm().timeout());
    }

    public LlmInsightService(LlmClient client, Executor executor, Duration timeout) {
        this.client = client;
        this.executor = executor;
        this.timeout = timeout;
        if (client == null) {
            log.info("No LLM API key configured; AI insights are disabled");
        }
    }

    /** Whether an LLM client is configured at all. */
    public boolean isEnabled() {
        return client != null;
    }

    public CompletableFuture<Optional<LlmInsight>> analyzeAsync(
            String code, String parameterTypes, String algorithmTypeHint) {
        if (client == null) {
            return CompletableFuture.completedFuture(Optional.empty());
        }
        CompletableFuture<Optional<LlmInsight>> call;
        try {
            call = CompletableFuture.supplyAsync(
                    () -> validated(client.analyze(code, parameterTypes, algorithmTypeHint)), executor);
        } catch (RuntimeException e) { // e.g. RejectedExecutionException when the pool is saturated
            log.warn("LLM call not started: {}", e.toString());
            return CompletableFuture.completedFuture(Optional.empty());
        }
        return call.orTimeout(timeout.toMillis(), TimeUnit.MILLISECONDS).handle((insight, error) -> {
            if (error != null) {
                log.warn("LLM unavailable: {}", rootCause(error).toString());
                call.cancel(true);
                return Optional.empty();
            }
            return insight;
        });
    }

    private static Optional<LlmInsight> validated(LlmInsight insight) {
        if (insight == null || !insight.isComplete()) {
            log.warn("LLM returned an incomplete insight; ignoring it");
            return Optional.empty();
        }
        return Optional.of(insight);
    }

    private static Throwable rootCause(Throwable t) {
        while (t.getCause() != null && t.getCause() != t) {
            t = t.getCause();
        }
        return t;
    }
}
