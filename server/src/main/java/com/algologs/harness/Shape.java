package com.algologs.harness;

/**
 * Input shape used for every generated input.
 *
 * <p>Plain Java on purpose: this class is copied into the job's temp directory and runs inside the
 * child JVM next to the user's code (see {@code server/docs/harness-protocol.md}).
 */
public enum Shape {
    /** Ascending order: best-case style input. */
    SORTED,
    /** Random order: average-case input. */
    RANDOM,
    /** Descending order: worst-case style input. */
    REVERSED
}
