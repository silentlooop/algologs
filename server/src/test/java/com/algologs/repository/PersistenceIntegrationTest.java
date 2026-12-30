package com.algologs.repository;

import static org.assertj.core.api.Assertions.assertThat;

import com.algologs.dto.AnalysisResultDto;
import com.algologs.dto.DataPoint;
import com.algologs.entity.Analysis;
import com.algologs.entity.AnalysisStatus;
import com.algologs.entity.Measurement;
import com.algologs.service.ResultAssembler;
import jakarta.persistence.EntityManager;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.jackson.JacksonAutoConfiguration;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Import;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;

/**
 * Flyway V1 migration + Hibernate schema validation + repositories + {@link ResultAssembler} against a real
 * Postgres. Skipped when Docker is unavailable (CI has Docker).
 */
@Testcontainers(disabledWithoutDocker = true)
@DataJpaTest(properties = {"spring.jpa.hibernate.ddl-auto=validate", "spring.flyway.enabled=true"})
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@ImportAutoConfiguration(JacksonAutoConfiguration.class)
@Import(ResultAssembler.class)
class PersistenceIntegrationTest {

    static final String TOO_SLOW = "≥ O(n³) or exponential (too slow to measure further)";

    @Container
    @ServiceConnection
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>(DockerImageName.parse("postgres:16-alpine"));

    @Autowired
    AnalysisRepository analyses;

    @Autowired
    MeasurementRepository measurements;

    @Autowired
    ResultAssembler assembler;

    @Autowired
    EntityManager em;

    // ---- migration ----

    @Test
    void migrationCreatesSchemaWithWidenedMeasuredColumnsAndRetryCount() {
        assertThat(scalar("select max(version) from flyway_schema_history where success")).isEqualTo("3");
        assertThat(scalar("select character_maximum_length from information_schema.columns "
                + "where table_name = 'analysis' and column_name = 'algorithm_type_hint'")).isEqualTo("50");

        for (String col : List.of("measured_best", "measured_average", "measured_worst", "measured_space")) {
            assertThat(scalar("select character_maximum_length from information_schema.columns "
                    + "where table_name = 'analysis' and column_name = '" + col + "'"))
                    .as(col).isEqualTo("100");
        }
        assertThat(scalar("select data_type from information_schema.columns "
                + "where table_name = 'analysis' and column_name = 'llm_insight'")).isEqualTo("jsonb");
        assertThat(scalar("select column_default from information_schema.columns "
                + "where table_name = 'analysis' and column_name = 'retry_count'")).isEqualTo("0");
        assertThat(scalar("select count(*) from pg_indexes where indexname in "
                + "('idx_analysis_status', 'idx_analysis_hash', 'idx_measurement_analysis')")).isEqualTo("3");
    }

    @Test
    void insertedRowGetsDatabaseDefaults() {
        em.createNativeQuery("insert into analysis (code, code_hash, status) values ('x', :h, 'QUEUED')")
                .setParameter("h", "d".repeat(64))
                .executeUpdate();
        Object[] row = (Object[]) em.createNativeQuery(
                        "select retry_count, uncertain, created_at is not null from analysis where code_hash = :h")
                .setParameter("h", "d".repeat(64))
                .getSingleResult();
        assertThat(((Number) row[0]).intValue()).isZero();
        assertThat(row[1]).isEqualTo(false);
        assertThat(row[2]).isEqualTo(true);
    }

    // ---- entity round-trip ----

    @Test
    void persistsAndReloadsAllAnalysisFields() {
        Analysis a = analysis("a", AnalysisStatus.DONE);
        a.setClassName("BubbleSort");
        a.setParameterTypes("int[]");
        a.setMeasuredBest(TOO_SLOW);
        a.setMeasuredAverage("O(n²)");
        a.setMeasuredWorst("O(n²)");
        a.setMeasuredSpace("O(1)");
        a.setConfidence(0.42);
        a.setUncertain(true);
        a.setLlmInsight("{\"algorithmName\":\"Bubble Sort\",\"expected\":{\"best\":\"O_N\"}}");
        a.setVerified(false);
        a.setSpeedupFactor(100.3);
        a.setSpeedupAtN(1000);
        a.setRetryCount(2);
        Instant started = Instant.parse("2026-12-14T10:00:00Z");
        a.setStartedAt(started);
        a.setFinishedAt(started.plusSeconds(30));
        Long id = analyses.saveAndFlush(a).getId();
        em.clear();

        Analysis loaded = analyses.findById(id).orElseThrow();
        assertThat(loaded.getCodeHash()).isEqualTo("a".repeat(64));
        assertThat(loaded.getStatus()).isEqualTo(AnalysisStatus.DONE);
        assertThat(loaded.getMeasuredBest()).isEqualTo(TOO_SLOW);
        assertThat(loaded.getConfidence()).isEqualTo(0.42);
        assertThat(loaded.getUncertain()).isTrue();
        assertThat(loaded.getVerified()).isFalse();
        assertThat(loaded.getSpeedupAtN()).isEqualTo(1000);
        assertThat(loaded.getRetryCount()).isEqualTo(2);
        assertThat(loaded.getCreatedAt()).isNotNull();
        assertThat(loaded.getStartedAt()).isEqualTo(started);
        assertThat(loaded.getFinishedAt()).isEqualTo(started.plusSeconds(30));
        assertThat(loaded.getLlmInsight()).contains("\"algorithmName\"").contains("Bubble Sort");

        // stored as a JSON object, not as a JSON string literal
        assertThat(scalar("select jsonb_typeof(llm_insight) from analysis where id = " + id)).isEqualTo("object");
        assertThat(scalar("select llm_insight->'expected'->>'best' from analysis where id = " + id)).isEqualTo("O_N");
    }

    // ---- result cache ----

    @Test
    void findsLatestDoneAnalysisByHashWithinCutoff() {
        Instant now = Instant.now();
        String hash = "c".repeat(64);
        save(analysis(hash, AnalysisStatus.DONE), now.minus(Duration.ofDays(8)));     // too old
        Analysis older = save(analysis(hash, AnalysisStatus.DONE), now.minus(Duration.ofDays(3)));
        Analysis latest = save(analysis(hash, AnalysisStatus.DONE), now.minus(Duration.ofHours(1)));
        save(analysis(hash, AnalysisStatus.FAILED), now.minus(Duration.ofMinutes(5)));  // not DONE
        save(analysis(hash, AnalysisStatus.RUNNING), now.minus(Duration.ofMinutes(1))); // not DONE
        save(analysis("e".repeat(64), AnalysisStatus.DONE), now);                       // other hash

        Instant cutoff = now.minus(Duration.ofDays(7));
        assertThat(analyses.findLatestDoneByCodeHashCreatedAfter(hash, null, cutoff))
                .get().extracting(Analysis::getId).isEqualTo(latest.getId());
        assertThat(analyses.findLatestDoneByCodeHashCreatedAfter(hash, null, now.minus(Duration.ofMinutes(30)))).isEmpty();
        assertThat(analyses.findLatestDoneByCodeHashCreatedAfter("f".repeat(64), null, cutoff)).isEmpty();
        assertThat(older.getId()).isLessThan(latest.getId());
    }

    // ---- stuck-job recovery ----

    @Test
    void findsRunningJobsStartedBeforeCutoff() {
        Instant now = Instant.now();
        Analysis stuck = running(now.minus(Duration.ofMinutes(10)));
        Analysis stuckNoStart = running(null);
        running(now.minus(Duration.ofSeconds(30)));                                   // still fresh
        Analysis doneOld = analysis("a".repeat(64), AnalysisStatus.DONE);
        doneOld.setStartedAt(now.minus(Duration.ofHours(1)));
        analyses.saveAndFlush(doneOld);                                               // not RUNNING

        List<Analysis> result = analyses.findRunningStartedBefore(now.minus(Duration.ofMinutes(3)));

        assertThat(result).extracting(Analysis::getId).containsExactly(stuckNoStart.getId(), stuck.getId());
        assertThat(analyses.countByStatus(AnalysisStatus.RUNNING)).isEqualTo(3);
    }

    // ---- measurements ----

    @Test
    void measurementsAreOrderedByShapeThenNAndCascadeOnDelete() {
        Analysis a = analyses.saveAndFlush(analysis("a".repeat(64), AnalysisStatus.RUNNING));
        Analysis other = analyses.saveAndFlush(analysis("b".repeat(64), AnalysisStatus.RUNNING));
        measurements.saveAll(List.of(
                new Measurement(a.getId(), "SORTED", 64, 0.3, 10),
                new Measurement(a.getId(), "RANDOM", 32, 0.2, 20),
                new Measurement(a.getId(), "SORTED", 16, 0.1, 30),
                new Measurement(a.getId(), "REVERSED", 16, 0.4, 40),
                new Measurement(a.getId(), "RANDOM", 16, 0.15, 50),
                new Measurement(other.getId(), "RANDOM", 16, 9.9, 99)));
        measurements.flush();

        List<Measurement> rows = measurements.findByAnalysisIdOrderByShapeAndN(a.getId());
        assertThat(rows).extracting(m -> m.getShape() + ":" + m.getN())
                .containsExactly("RANDOM:16", "RANDOM:32", "REVERSED:16", "SORTED:16", "SORTED:64");
        assertThat(rows.get(0).getTimeMs()).isEqualTo(0.15);
        assertThat(rows.get(0).getMemoryBytes()).isEqualTo(50L);

        assertThat(measurements.deleteByAnalysisId(other.getId())).isEqualTo(1);

        em.createNativeQuery("delete from analysis where id = :id").setParameter("id", a.getId()).executeUpdate();
        em.clear();
        assertThat(measurements.count()).isZero();
    }

    // ---- assembler against the database ----

    @Test
    void assemblerLoadsMeasurementsFromDatabase() {
        Analysis a = analysis("a".repeat(64), AnalysisStatus.DONE);
        a.setMeasuredBest("O(n²)");
        a.setMeasuredAverage("O(n²)");
        a.setMeasuredWorst("O(n²)");
        a.setMeasuredSpace("O(1)");
        a.setLlmInsight("""
                {"algorithmName":"Bubble Sort","category":"SORTING",
                 "expected":{"best":"O_N2","average":"O_N2","worst":"O_N2","space":"O_1"},
                 "optimized":{"best":"O_N","average":"O_N_LOG_N","worst":"O_N_LOG_N","space":"O_1"},
                 "hint":"Sort by dividing the input.","confidence":0.95}
                """);
        a.setVerified(true);
        a.setFinishedAt(Instant.now());
        a = analyses.saveAndFlush(a);
        measurements.saveAll(List.of(
                new Measurement(a.getId(), "REVERSED", 16, 0.4, 0),
                new Measurement(a.getId(), "SORTED", 16, 0.1, 0),
                new Measurement(a.getId(), "RANDOM", 16, 0.2, 128)));
        measurements.flush();
        em.clear();

        AnalysisResultDto dto = assembler.toDto(analyses.findById(a.getId()).orElseThrow());

        assertThat(dto.publicId()).isEqualTo(a.getPublicId());
        assertThat(dto.llmAvailable()).isTrue();
        assertThat(dto.algorithmName()).isEqualTo("Bubble Sort");
        assertThat(dto.expected().best()).isEqualTo("O(n²)");
        assertThat(dto.verified()).isTrue();
        assertThat(dto.mismatches()).isEmpty();
        assertThat(dto.timeCurve()).containsExactly(
                new DataPoint("SORTED", 16, 0.1),
                new DataPoint("RANDOM", 16, 0.2),
                new DataPoint("REVERSED", 16, 0.4));
        assertThat(dto.memoryCurve()).contains(new DataPoint("RANDOM", 16, 128.0));
        assertThat(dto.createdAt()).isNotNull();
    }

    // ---- helpers ----

    private static Analysis analysis(String hashOrChar, AnalysisStatus status) {
        String hash = hashOrChar.length() == 64 ? hashOrChar : hashOrChar.repeat(64);
        Analysis a = new Analysis("public class X { public static void solve(int[] a) {} }", hash, "127.0.0.1");
        a.setStatus(status);
        return a;
    }

    private Analysis save(Analysis a, Instant createdAt) {
        a.setCreatedAt(createdAt.truncatedTo(ChronoUnit.MICROS));
        return analyses.saveAndFlush(a);
    }

    private Analysis running(Instant startedAt) {
        Analysis a = analysis("r".repeat(64), AnalysisStatus.RUNNING);
        a.setStartedAt(startedAt);
        return analyses.saveAndFlush(a);
    }

    private String scalar(String sql) {
        Object v = em.createNativeQuery(sql).getSingleResult();
        return v == null ? null : v.toString();
    }
}
