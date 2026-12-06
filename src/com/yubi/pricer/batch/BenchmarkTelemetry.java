package com.yubi.pricer.batch;

/**
 * Quantitative execution metrics comparing Exact DECIMAL128 vs. Fast Primitive pricing paths.
 */
public record BenchmarkTelemetry(
        int warmupCount,
        int batchSize,
        int threads,
        double totalExactMs,
        double exactBondsPerSec,
        double exactP50Us,
        double exactP95Us,
        double exactP99Us,
        double totalFastMs,
        double fastBondsPerSec,
        double fastP50Us,
        double fastP95Us,
        double fastP99Us,
        double speedupFactor,
        double maxExactVsFastDiffPct
) {
}
