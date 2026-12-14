package com.algologs.entity;

/** Lifecycle of an {@link Analysis} job, stored as its name in {@code analysis.status}. */
public enum AnalysisStatus {
    QUEUED,
    RUNNING,
    DONE,
    FAILED;

    public boolean isTerminal() {
        return this == DONE || this == FAILED;
    }
}
