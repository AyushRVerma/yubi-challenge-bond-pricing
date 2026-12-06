package com.yubi.pricer.model;

import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * Effective-dated coupon rate step for step-up / step-down bond structures.
 */
public record CouponStep(LocalDate effectiveDate, BigDecimal couponRate) {
    public CouponStep {
        if (effectiveDate == null || couponRate == null) {
            throw new IllegalArgumentException("CouponStep effectiveDate and couponRate must not be null");
        }
        if (couponRate.compareTo(BigDecimal.ZERO) < 0) {
            throw new IllegalArgumentException("Coupon rate step must be non-negative: " + couponRate);
        }
    }
}
