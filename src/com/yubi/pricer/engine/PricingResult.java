package com.yubi.pricer.engine;

import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * Authoritative high-precision bond valuation and risk output.
 */
public record PricingResult(
        String bondId,
        LocalDate settlementDate,
        BigDecimal dirtyPrice,
        BigDecimal cleanPrice,
        BigDecimal accruedInterest,
        BigDecimal dirtyPricePct,
        BigDecimal cleanPricePct,
        BigDecimal yieldToMaturity,
        BigDecimal yieldToWorst,
        BigDecimal zSpread,
        BigDecimal macaulayDuration,
        BigDecimal modifiedDuration,
        BigDecimal dv01,
        BigDecimal convexity,
        int futureCashFlowCount,
        boolean exDividend
) {
}
