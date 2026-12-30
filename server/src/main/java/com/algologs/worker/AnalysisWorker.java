package com.algologs.worker;

import com.algologs.complexity.Complexity;
import com.algologs.config.AnalysisProperties;
import com.algologs.entity.Analysis;
import com.algologs.entity.AnalysisStatus;
import com.algologs.entity.Measurement;
import com.algologs.llm.LlmInsight;
import com.algologs.llm.LlmInsightService;
import com.algologs.llm.LlmVerifier;
import com.algologs.repository.AnalysisRepository;
import com.algologs.repository.MeasurementRepository;
import com.algologs.service.ProgressPublisher;
import com.algologs.service.QueueService;
import com.algologs.service.ResultAssembler;
import com.algologs.worker.CodeRunner.MeasurementLine;
import com.algologs.worker.CodeRunner.RunResult;
import com.algologs.worker.CodeRunner.StartInfo;
import com.algologs.worker.ComplexityClassifier.ComplexityProfile;
import com.algologs.worker.ComplexityClassifier.Sample;
import com.fasterxml.jackson.annotation.JsonAutoDetect.Visibility;
import com.fasterxml.jackson.annotation.PropertyAccessor;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.ObjectWriter;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.ToDoubleFunction;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.SmartLifecycle;
import org.springframework.stereotype.Component;

/**
 * Background job processing: {@code concurrency} worker threads (default 1, so measurements don't
 * compete for CPU) each {@code BRPOP} a job id from Redis and run it:
 *
 * <ol>
 *   <li>mark {@code RUNNING} ({@code started_at}) and publish {@code STATUS};
 *   <li>run {@link CodeRunner}; when the harness starts measuring ({@code START}), the LLM call starts
 *       in parallel with the parameter types and the user's category hint;
 *   <li>save and publish every measurement as it arrives;
 *   <li>classify each shape (best = SORTED, average = RANDOM, worst = REVERSED; order-less types use
 *       RANDOM for all three; space = RANDOM memory);
 *   <li>join the LLM (bounded by its own timeout), verify, compute the speedup;
 *   <li>save {@code DONE} ({@code finished_at}) and publish {@code RESULT}.
 * </ol>
 *
 * Any failure saves {@code FAILED} with an error code and publishes {@code ERROR}. Started on
 * application startup unless {@code algologs.worker.enabled=false}; stopped cleanly on shutdown (a
 * job in flight is aborted and put back on the queue).
 */
@Component
public class AnalysisWorker implements SmartLifecycle {

    private static final Logger log = LoggerFactory.getLogger(AnalysisWorker.class);

    /** BRPOP timeout: short, so a stopping worker notices quickly. */
    static final Duration POLL_TIMEOUT = Duration.ofSeconds(2);
    private static final Duration QUEUE_ERROR_BACKOFF = Duration.ofSeconds(2);
    private static final Duration STOP_TIMEOUT = Duration.ofSeconds(15);
    private static final int MAX_PARAMETER_TYPES_LENGTH = 500;
    private static final int MAX_CLASS_NAME_LENGTH = 100;

    private final QueueService queue;
    private final AnalysisRepository analyses;
    private final MeasurementRepository measurements;
    private final CodeRunner runner;
    private final LlmInsightService llm;
    private final SpeedupCalculator speedup;
    private final ResultAssembler assembler;
    private final ProgressPublisher publisher;
    /** Writes only the record components ({@code isComplete()} helpers are not stored). */
    private final ObjectWriter insightWriter;
    private final ComplexityClassifier classifier;
    private final boolean enabled;
    private final int concurrency;

    private final Object lifecycleLock = new Object();
    private volatile boolean running;
    private final List<Thread> threads = new ArrayList<>();

    public AnalysisWorker(
            AnalysisProperties properties,
            QueueService queue,
            AnalysisRepository analyses,
            MeasurementRepository measurements,
            CodeRunner runner,
            LlmInsightService llm,
            SpeedupCalculator speedup,
            ResultAssembler assembler,
            ProgressPublisher publisher,
            ObjectMapper mapper) {
        this.queue = queue;
        this.analyses = analyses;
        this.measurements = measurements;
        this.runner = runner;
        this.llm = llm;
        this.speedup = speedup;
        this.assembler = assembler;
        this.publisher = publisher;
        this.insightWriter = mapper.copy().setVisibility(PropertyAccessor.IS_GETTER, Visibility.NONE).writer();
        AnalysisProperties.Measurement m = properties.measurement();
        this.classifier = new ComplexityClassifier(
                m.minSizes(), m.classifyMinTime().toNanos() / 1e6, m.uncertainConfidence(), m.flatMemoryBytes());
        this.enabled = properties.worker().enabled();
        this.concurrency = properties.worker().concurrency();
    }

    // ------------------------------------------------------------------ lifecycle

    @Override
    public boolean isAutoStartup() {
        return enabled;
    }

    @Override
    public void start() {
        synchronized (lifecycleLock) {
            if (running) {
                return;
            }
            running = true;
            threads.clear();
            for (int i = 0; i < concurrency; i++) {
                threads.add(Thread.ofPlatform().name("analysis-worker-" + i).start(this::loop));
            }
            log.info("Started {} analysis worker(s)", concurrency);
        }
    }

    /** Stops polling, aborts runs in flight (their jobs are requeued) and waits for the threads to end. */
    @Override
    public void stop() {
        synchronized (lifecycleLock) {
            if (!running) {
                return;
            }
            running = false;
            runner.abortAll();
            long deadline = System.nanoTime() + STOP_TIMEOUT.toNanos();
            for (Thread t : threads) {
                try {
                    long left = Math.max(1, (deadline - System.nanoTime()) / 1_000_000);
                    t.join(left);
                    if (t.isAlive()) {
                        log.warn("Worker thread {} did not stop in time; interrupting it", t.getName());
                        t.interrupt();
                    }
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    break;
                }
            }
            threads.clear();
            log.info("Analysis workers stopped");
        }
    }

    @Override
    public boolean isRunning() {
        return running;
    }

    private void loop() {
        while (running) {
            Optional<Long> next;
            try {
                next = queue.dequeue(POLL_TIMEOUT);
            } catch (RuntimeException e) {
                if (!running) {
                    break;
                }
                log.warn("Could not read the job queue: {}", e.toString());
                sleep(QUEUE_ERROR_BACKOFF);
                continue;
            }
            if (next.isPresent()) {
                if (!running) { // popped during shutdown: put it back untouched
                    requeueQuietly(next.get());
                    break;
                }
                process(next.get());
            }
        }
    }

    // ------------------------------------------------------------------ one job

    /** Runs one job end to end. Never throws; failures are saved as {@code FAILED}. */
    public void process(long jobId) {
        Analysis analysis;
        try {
            analysis = analyses.findById(jobId).orElse(null);
            if (analysis == null) {
                log.warn("Dequeued analysis {} does not exist; skipping", jobId);
                return;
            }
            if (analysis.getStatus() != AnalysisStatus.QUEUED) {
                log.info("Skipping analysis {} with status {}", jobId, analysis.getStatus());
                return;
            }
            measurements.deleteByAnalysisId(jobId); // partial rows of an earlier, interrupted attempt
            analysis.setStatus(AnalysisStatus.RUNNING);
            analysis.setStartedAt(Instant.now());
            analysis.setFinishedAt(null);
            analysis.setErrorCode(null);
            analysis.setErrorMessage(null);
            analysis = analyses.save(analysis);
        } catch (RuntimeException e) {
            log.error("Could not start analysis {}", jobId, e);
            return;
        }
        UUID publicId = analysis.getPublicId();
        publisher.publishStatus(publicId, AnalysisStatus.RUNNING);

        AtomicReference<CompletableFuture<Optional<LlmInsight>>> insightFuture = new AtomicReference<>();
        try {
            Analysis job = analysis;
            RunResult result = runner.run(jobId, job.getCode(), new CodeRunner.Listener() {
                @Override
                public void onStart(StartInfo start) {
                    String parameterTypes = String.join(", ", start.parameterTypes());
                    job.setClassName(truncate(start.className(), MAX_CLASS_NAME_LENGTH));
                    job.setParameterTypes(truncate(parameterTypes, MAX_PARAMETER_TYPES_LENGTH));
                    // Measurement begins now: run the LLM call in parallel.
                    insightFuture.set(llm.analyzeAsync(job.getCode(), parameterTypes, job.getAlgorithmTypeHint()));
                }

                @Override
                public void onMeasurement(MeasurementLine m) {
                    measurements.save(new Measurement(jobId, m.shape(), m.n(), m.timeMs(), m.memoryBytes()));
                    publisher.publishMeasurement(publicId, m.shape(), m.n(), m.timeMs(), m.memoryBytes());
                }
            });
            if (job.getClassName() == null && result.className() != null) {
                job.setClassName(truncate(result.className(), MAX_CLASS_NAME_LENGTH));
            }
            if (!result.ok()) {
                cancel(insightFuture.get());
                fail(job, result.errorCode(), result.errorMessage());
                return;
            }
            complete(job, result, insightFuture.get());
        } catch (CodeRunner.RunAbortedException e) {
            cancel(insightFuture.get());
            log.info("Analysis {} was interrupted by shutdown; requeueing it", jobId);
            putBack(analysis);
        } catch (RuntimeException e) {
            cancel(insightFuture.get());
            log.error("Analysis {} failed unexpectedly", jobId, e);
            fail(analysis, ErrorCode.INTERNAL_ERROR, "Internal error while analyzing your code. Please try again.");
        }
    }

    private void complete(Analysis job, RunResult result, CompletableFuture<Optional<LlmInsight>> insightFuture) {
        ComplexityProfile profile = classify(result);
        job.setMeasuredBest(profile.best().label());
        job.setMeasuredAverage(profile.average().label());
        job.setMeasuredWorst(profile.worst().label());
        job.setMeasuredSpace(profile.space().label());
        job.setConfidence(profile.confidence());
        job.setUncertain(profile.uncertain());

        // Already bounded by the LLM timeout, which started together with measurement.
        Optional<LlmInsight> insight = insightFuture == null ? Optional.empty() : insightFuture.join();
        job.setLlmInsight(null);
        job.setVerified(null);
        job.setSpeedupFactor(null);
        job.setSpeedupAtN(null);
        insight.ifPresent(i -> {
            job.setLlmInsight(toJson(i));
            job.setVerified(LlmVerifier.verify(profile, i.expected()).verified());
            Complexity measuredWorst = profile.worst().complexity(); // null when too slow to classify
            SpeedupCalculator.Speedup s = speedup.calculate(measuredWorst, i.optimized().worst().toComplexity());
            if (s != null) {
                job.setSpeedupFactor(s.factor());
                job.setSpeedupAtN(s.atN());
            }
        });

        job.setStatus(AnalysisStatus.DONE);
        job.setFinishedAt(Instant.now());
        Analysis saved = analyses.save(job);
        publisher.publishResult(assembler.toDto(saved));
        log.info("Analysis {} done: best {}, average {}, worst {}, space {} (LLM {})", saved.getId(),
                saved.getMeasuredBest(), saved.getMeasuredAverage(), saved.getMeasuredWorst(),
                saved.getMeasuredSpace(), insight.isPresent() ? "available" : "unavailable");
    }

    /** best = SORTED, average = RANDOM, worst = REVERSED (RANDOM for all three when order-less), space = RANDOM memory. */
    ComplexityProfile classify(RunResult result) {
        List<MeasurementLine> rows = result.measurements();
        boolean orderless = result.start() != null && result.start().orderless();
        List<Sample> randomTime = samples(rows, "RANDOM", MeasurementLine::timeMs);
        List<Sample> randomMemory = samples(rows, "RANDOM", m -> (double) m.memoryBytes());
        return classifier.profile(
                orderless ? null : samples(rows, "SORTED", MeasurementLine::timeMs),
                randomTime,
                orderless ? null : samples(rows, "REVERSED", MeasurementLine::timeMs),
                randomMemory);
    }

    private static List<Sample> samples(List<MeasurementLine> rows, String shape, ToDoubleFunction<MeasurementLine> value) {
        return rows.stream()
                .filter(m -> shape.equals(m.shape()))
                .map(m -> new Sample(m.n(), value.applyAsDouble(m)))
                .toList();
    }

    private void fail(Analysis job, ErrorCode code, String message) {
        try {
            job.setStatus(AnalysisStatus.FAILED);
            job.setErrorCode(code.name());
            job.setErrorMessage(message);
            job.setFinishedAt(Instant.now());
            analyses.save(job);
        } catch (RuntimeException e) {
            log.error("Could not save the failure of analysis {}", job.getId(), e);
        }
        publisher.publishError(job.getPublicId(), code.name(), message);
        log.info("Analysis {} failed: {}", job.getId(), code);
    }

    /** Shutdown interrupted the job: back to {@code QUEUED} without using up a retry. */
    private void putBack(Analysis job) {
        try {
            job.setStatus(AnalysisStatus.QUEUED);
            job.setStartedAt(null);
            analyses.save(job);
            queue.requeue(job.getId());
        } catch (RuntimeException e) {
            // Left RUNNING (or QUEUED without a queue entry): stuck-job recovery picks RUNNING jobs up.
            log.error("Could not requeue analysis {}; stuck-job recovery will retry it", job.getId(), e);
        }
    }

    private void requeueQuietly(long jobId) {
        try {
            queue.requeue(jobId);
        } catch (RuntimeException e) {
            log.error("Could not put analysis {} back on the queue", jobId, e);
        }
    }

    private String toJson(LlmInsight insight) {
        try {
            return insightWriter.writeValueAsString(insight);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Could not serialize the LLM insight", e);
        }
    }

    private static void cancel(CompletableFuture<?> future) {
        if (future != null) {
            future.cancel(true);
        }
    }

    private static String truncate(String s, int max) {
        return s == null || s.length() <= max ? s : s.substring(0, max);
    }

    private static void sleep(Duration d) {
        try {
            Thread.sleep(d);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
