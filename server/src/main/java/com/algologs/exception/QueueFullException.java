package com.algologs.exception;

/** The job queue reached {@code algologs.queue.max-length}. Mapped to HTTP 503. */
public class QueueFullException extends RuntimeException {

    public QueueFullException(int maxLength) {
        super("The analysis queue is full (" + maxLength + " jobs). Please try again in a minute.");
    }
}
