package com.yubi.pricer.curve;

import java.math.BigDecimal;

/**
 * Immutable curve vertex pairing tenor in years with zero rate and discount factor.
 */
public record CurvePoint(BigDecimal tenorYears, BigDecimal zeroRate, BigDecimal discountFactor) {
    public CurvePoint {
        if (tenorYears == null || zeroRate == null || discountFactor == null) {
            throw new IllegalArgumentException("CurvePoint fields must not be null");
        }
        if (tenorYears.compareTo(BigDecimal.ZERO) < 0) {
            throw new IllegalArgumentException("Tenor must be non-negative: " + tenorYears);
        }
        if (discountFactor.compareTo(BigDecimal.ZERO) <= 0) {
            throw new IllegalArgumentException("Discount factor must be strictly positive: " + discountFactor);
        }
    }
}
