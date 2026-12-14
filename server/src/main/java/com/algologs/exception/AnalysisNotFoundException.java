package com.algologs.exception;

/** No analysis with the requested id. Mapped to HTTP 404. */
public class AnalysisNotFoundException extends RuntimeException {

    public AnalysisNotFoundException(long id) {
        super("Analysis " + id + " not found.");
    }
}
