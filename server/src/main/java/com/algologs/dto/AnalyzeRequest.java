package com.algologs.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * Body of {@code POST /api/analyses}.
 *
 * @param code the Java class to analyze; must not be blank and at most {@code algologs.code.max-size-bytes}
 *     (20 KB) of UTF-8
 * @param algorithmTypeHint the "Algorithm type" dropdown value (e.g. {@code "Sorting"}), or {@code null} for
 *     Auto-detect; only ever passed to the LLM as a hint
 */
public record AnalyzeRequest(
        @NotBlank(message = "code must not be empty") @MaxCodeSize String code,
        @Size(max = 50, message = "algorithmTypeHint must be at most 50 characters") String algorithmTypeHint) {}
