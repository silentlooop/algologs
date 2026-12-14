package com.algologs.dto;

/**
 * One point of a growth curve. {@code shape} is {@code SORTED}, {@code RANDOM} or {@code REVERSED};
 * {@code value} is milliseconds in {@code timeCurve} and allocated bytes in {@code memoryCurve}.
 */
public record DataPoint(String shape, int n, double value) {}
