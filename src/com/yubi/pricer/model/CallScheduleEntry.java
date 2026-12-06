package com.yubi.pricer.model;

import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * Embedded issuer call exercise date and call price (as percentage of remaining par, e.g., 102.50).
 */
public record CallScheduleEntry(LocalDate callDate, BigDecimal callPricePct) {
    public CallScheduleEntry {
        if (callDate == null || callPricePct == null || callPricePct.compareTo(BigDecimal.ZERO) <= 0) {
            throw new IllegalArgumentException("Invalid call schedule entry: " + callDate + " / " + callPricePct);
        }
    }
}
