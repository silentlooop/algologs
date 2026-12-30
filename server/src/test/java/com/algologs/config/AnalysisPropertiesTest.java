package com.algologs.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Configuration;

/** Binds the real application.yml (no DB/Redis needed) and checks the spec's Limits table. */
@SpringBootTest(
        classes = AnalysisPropertiesTest.Config.class,
        webEnvironment = SpringBootTest.WebEnvironment.NONE)
class AnalysisPropertiesTest {

    @Configuration(proxyBeanMethods = false)
    @EnableConfigurationProperties(AnalysisProperties.class)
    static class Config {}

    @Autowired
    private AnalysisProperties props;

    @Test
    void bindsAllLimitsFromApplicationYml() {
        assertThat(props.code().maxSizeBytes()).isEqualTo(20 * 1024);
        assertThat(props.compile().timeout()).isEqualTo(Duration.ofSeconds(15));

        var m = props.measurement();
        assertThat(m.maxRunTimePerSize()).isEqualTo(Duration.ofMillis(300));
        assertThat(m.startN()).isEqualTo(16);
        assertThat(m.maxN()).isEqualTo(131_072);
        assertThat(m.minSizes()).isEqualTo(5);
        assertThat(m.warmupRuns()).isEqualTo(3);
        assertThat(m.timedRuns()).isEqualTo(5);
        assertThat(m.batchMinTime()).isEqualTo(Duration.ofMillis(2));
        assertThat(m.classifyMinTime()).isEqualTo(Duration.ofNanos(50_000));
        assertThat(m.flatMemoryBytes()).isEqualTo(1024);
        assertThat(m.uncertainConfidence()).isEqualTo(0.15);

        assertThat(props.job().budget()).isEqualTo(Duration.ofSeconds(90));
        assertThat(props.childJvm().heapMb()).isEqualTo(256);
        assertThat(props.childJvm().stackMb()).isEqualTo(16);

        assertThat(props.llm().timeout()).isEqualTo(Duration.ofSeconds(20));
        assertThat(props.llm().temperature()).isEqualTo(0.1);
        assertThat(props.llm().model()).isNotBlank();

        assertThat(props.rateLimit().anonPerMinute()).isEqualTo(3);
        assertThat(props.rateLimit().userPerMinute()).isEqualTo(20);
        assertThat(props.rateLimit().trustedProxyHops()).isEqualTo(1);
        assertThat(props.queue().maxLength()).isEqualTo(200);
        assertThat(props.queue().key()).isNotBlank();
        assertThat(props.worker().concurrency()).isEqualTo(1);
        assertThat(props.worker().enabled()).isTrue();

        var stuck = props.stuckJobRecovery();
        assertThat(stuck.interval()).isEqualTo(Duration.ofMinutes(2));
        assertThat(stuck.staleAfter()).isEqualTo(Duration.ofMinutes(3));
        assertThat(stuck.maxRetries()).isEqualTo(2);

        assertThat(props.resultCache().ttl()).isEqualTo(Duration.ofDays(7));
        assertThat(props.cors().allowedOrigins())
                .contains("https://algologs-client.vercel.app", "http://localhost:5173");
    }
}
