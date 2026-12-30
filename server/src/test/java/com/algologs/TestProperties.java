package com.algologs;

import com.algologs.config.AnalysisProperties;
import java.time.Duration;
import java.util.List;

/** {@link AnalysisProperties} for tests without Spring: the spec defaults, with a faster measurement ladder. */
public final class TestProperties {

    private TestProperties() {}

    /** Ladder up to {@code maxN}, stopping a shape at {@code maxRunTimePerSize}, with the given job budget. */
    public static AnalysisProperties fast(int maxN, Duration maxRunTimePerSize, Duration jobBudget) {
        return new AnalysisProperties(
                new AnalysisProperties.Code(20 * 1024),
                new AnalysisProperties.Compile(Duration.ofSeconds(15)),
                new AnalysisProperties.Measurement(
                        maxRunTimePerSize, 16, maxN, 5, 3, 5,
                        Duration.ofMillis(2), Duration.ofNanos(50_000), 1024, 0.15),
                new AnalysisProperties.Job(jobBudget),
                new AnalysisProperties.ChildJvm(256, 16),
                new AnalysisProperties.Llm(Duration.ofSeconds(20), 0.1, "test-model", ""),
                new AnalysisProperties.RateLimit(20, 300, 3, 30, 60, 1),
                new AnalysisProperties.Queue("test:queue", 200),
                new AnalysisProperties.Worker(false, 1),
                new AnalysisProperties.StuckJobRecovery(Duration.ofMinutes(2), Duration.ofMinutes(3), 2),
                new AnalysisProperties.ResultCache(Duration.ofDays(7)),
                new AnalysisProperties.Cors(List.of("http://localhost:5173")));
    }
}
