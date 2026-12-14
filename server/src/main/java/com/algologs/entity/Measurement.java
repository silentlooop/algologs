package com.algologs.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/**
 * One measured input size of one shape for an {@link Analysis}. The worker inserts one row per NDJSON
 * line from the child JVM. {@code shape} is {@code SORTED}, {@code RANDOM} or {@code REVERSED}.
 *
 * <p>The analysis is referenced by id (not a JPA association) so inserts never load the parent row;
 * the database cascades deletes.
 */
@Entity
@Table(name = "measurement")
public class Measurement {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "analysis_id", nullable = false)
    private Long analysisId;

    @Column(name = "shape", nullable = false, length = 10)
    private String shape;

    @Column(name = "n", nullable = false)
    private int n;

    @Column(name = "time_ms", nullable = false)
    private double timeMs;

    @Column(name = "memory_bytes", nullable = false)
    private long memoryBytes;

    protected Measurement() {
        // for JPA
    }

    public Measurement(Long analysisId, String shape, int n, double timeMs, long memoryBytes) {
        this.analysisId = analysisId;
        this.shape = shape;
        this.n = n;
        this.timeMs = timeMs;
        this.memoryBytes = memoryBytes;
    }

    public Long getId() {
        return id;
    }

    public Long getAnalysisId() {
        return analysisId;
    }

    public String getShape() {
        return shape;
    }

    public int getN() {
        return n;
    }

    public double getTimeMs() {
        return timeMs;
    }

    public long getMemoryBytes() {
        return memoryBytes;
    }
}
