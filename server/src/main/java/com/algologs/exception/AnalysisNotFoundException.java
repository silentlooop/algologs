package com.algologs.exception;

import java.util.UUID;

/** No analysis with the requested id. Mapped to HTTP 404. */
public class AnalysisNotFoundException extends RuntimeException {

    public AnalysisNotFoundException(UUID publicId) {
        super("Analysis " + publicId + " not found.");
    }
}
