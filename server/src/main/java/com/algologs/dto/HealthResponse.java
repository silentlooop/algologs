package com.algologs.dto;

/** Body of {@code GET /api/health}. */
public record HealthResponse(String status, long queueLength) {}
