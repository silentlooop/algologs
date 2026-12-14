package com.algologs;

import static org.assertj.core.api.Assertions.assertThat;

import com.algologs.dto.HealthResponse;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.context.annotation.Import;
import org.testcontainers.junit.jupiter.Testcontainers;

/** Full application context against real Postgres + Redis. Skipped when Docker is unavailable. */
@Testcontainers(disabledWithoutDocker = true)
@Import(TestcontainersConfiguration.class)
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        // Jobs stay QUEUED: the background worker would otherwise pick up what these tests enqueue.
        properties = "algologs.worker.enabled=false")
class AlgologsApplicationTests {

    @Autowired
    private TestRestTemplate rest;

    @Test
    void contextStartsAndHealthIsUp() {
        HealthResponse health = rest.getForObject("/api/health", HealthResponse.class);
        assertThat(health).isNotNull();
        assertThat(health.status()).isEqualTo("UP");
    }
}
