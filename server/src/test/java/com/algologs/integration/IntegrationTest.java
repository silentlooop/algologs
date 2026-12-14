package com.algologs.integration;

import com.algologs.TestcontainersConfiguration;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * Full app on a random port against real Postgres + Redis (one shared, cached context for all integration
 * tests). Skipped when Docker is unavailable; CI has Docker. The analysis worker is disabled here; see
 * {@code AnalysisWorkerIntegrationTest} for the end-to-end run.
 */
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
@Testcontainers(disabledWithoutDocker = true)
@Import(TestcontainersConfiguration.class)
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        // Jobs stay QUEUED: the background worker would otherwise pick up what these tests enqueue.
        properties = "algologs.worker.enabled=false")
public @interface IntegrationTest {}
