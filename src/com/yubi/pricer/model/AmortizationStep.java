package com.yubi.pricer.model;

import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * Principal amortization schedule entry expressed as fraction of original face notional in (0, 1].
 */
public record AmortizationStep(LocalDate paymentDate, BigDecimal principalFraction) {
    public AmortizationStep {
        if (paymentDate == null || principalFraction == null) {
            throw new IllegalArgumentException("AmortizationStep paymentDate and principalFraction must not be null");
        }
        if (principalFraction.compareTo(BigDecimal.ZERO) <= 0 || principalFraction.compareTo(BigDecimal.ONE) > 0) {
            throw new IllegalArgumentException("principalFraction must be in (0, 1]: " + principalFraction);
        }
    }
}
