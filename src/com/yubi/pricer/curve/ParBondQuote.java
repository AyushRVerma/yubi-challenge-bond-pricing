package com.yubi.pricer.curve;

import com.yubi.pricer.model.Frequency;

import java.math.BigDecimal;

/**
 * Market par bond quote used for Par-to-Zero curve bootstrapping.
 */
public record ParBondQuote(BigDecimal maturityYears, BigDecimal parCouponRate, Frequency frequency) {
    public ParBondQuote {
        if (maturityYears == null || maturityYears.compareTo(BigDecimal.ZERO) <= 0) {
            throw new IllegalArgumentException("maturityYears must be positive: " + maturityYears);
        }
        if (parCouponRate == null || parCouponRate.compareTo(BigDecimal.ZERO) < 0) {
            throw new IllegalArgumentException("parCouponRate must be non-negative: " + parCouponRate);
        }
        if (frequency == null || frequency == Frequency.ZERO) {
            frequency = Frequency.SEMI_ANNUAL;
        }
    }
}
