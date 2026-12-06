package com.yubi.pricer.engine;

/**
 * Zero-allocation primitive pricing output used by the high-throughput fast path.
 */
public record FastPricingResult(
        String bondId,
        double dirtyPrice,
        double cleanPrice,
        double accruedInterest,
        double yieldToMaturity,
        double modifiedDuration,
        double dv01,
        double convexity
) {
}
