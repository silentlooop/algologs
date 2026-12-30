package com.algologs.exception;

/** Deleting an analysis that is still queued or running: the worker is using the row. */
public class AnalysisBusyException extends RuntimeException {

    public AnalysisBusyException() {
        super("This analysis is still running. Delete it once it has finished.");
    }
}
