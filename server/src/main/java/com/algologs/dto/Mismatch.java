package com.algologs.dto;

import com.fasterxml.jackson.annotation.JsonProperty;

/**
 * A measured complexity that differs from the LLM's expected one, serialized as
 * {@code { "case": "best", "measured": "O(n²)", "expected": "O(n)" }}. {@code case} is one of
 * {@code best}, {@code average}, {@code worst}, {@code space}.
 */
public record Mismatch(@JsonProperty("case") String caseName, String measured, String expected) {}
