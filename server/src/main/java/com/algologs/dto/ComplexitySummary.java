package com.algologs.dto;

/**
 * Best / average / worst time complexity plus space complexity, as display strings
 * (e.g. {@code "O(n²)"}). Any field may be {@code null} when unknown.
 */
public record ComplexitySummary(String best, String average, String worst, String space) {}
