package com.algologs.dto;

/** Calculated (never LLM-provided) speedup of the optimized complexity over the measured worst case at {@code atN}. */
public record Speedup(double factor, int atN) {}
