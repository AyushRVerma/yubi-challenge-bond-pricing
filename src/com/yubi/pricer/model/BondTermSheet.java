package com.yubi.pricer.model;

import com.yubi.pricer.calendar.BusinessDayConvention;
import com.yubi.pricer.daycount.DayCountConvention;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/**
 * Immutable institutional bond term-sheet specification.
 */
public record BondTermSheet(
        String bondId,
        LocalDate issueDate,
        LocalDate maturityDate,
        BigDecimal faceValue,
        BigDecimal couponRate,
        Frequency frequency,
        DayCountConvention dayCount,
        BusinessDayConvention businessDayConvention,
        String calendarId,
        boolean endOfMonth,
        StubType stubType,
        int settlementLagDays,
        int exDividendDays,
        List<CouponStep> couponSteps,
        List<AmortizationStep> amortizationSchedule,
        List<CallScheduleEntry> callSchedule,
        BigDecimal zSpread
) {
    public BondTermSheet {
        if (bondId == null || bondId.isBlank()) {
            throw new IllegalArgumentException("bondId must not be blank");
        }
        if (issueDate == null || maturityDate == null || !maturityDate.isAfter(issueDate)) {
            throw new IllegalArgumentException("maturityDate must be strictly after issueDate for " + bondId);
        }
        if (faceValue == null || faceValue.compareTo(BigDecimal.ZERO) <= 0) {
            throw new IllegalArgumentException("faceValue must be positive for " + bondId);
        }
        if (couponRate == null || couponRate.compareTo(BigDecimal.ZERO) < 0) {
            throw new IllegalArgumentException("couponRate must be non-negative for " + bondId);
        }
        if (frequency == null || dayCount == null) {
            throw new IllegalArgumentException("frequency and dayCount must not be null for " + bondId);
        }
        if (businessDayConvention == null) {
            businessDayConvention = BusinessDayConvention.MODIFIED_FOLLOWING;
        }
        if (calendarId == null || calendarId.isBlank()) {
            calendarId = "WEEKEND_ONLY";
        }
        if (stubType == null) {
            stubType = StubType.AUTO_SHORT_FRONT;
        }
        if (settlementLagDays < 0 || exDividendDays < 0) {
            throw new IllegalArgumentException("settlementLagDays and exDividendDays must be >= 0");
        }
        couponSteps = couponSteps == null ? List.of() : List.copyOf(couponSteps);
        amortizationSchedule = amortizationSchedule == null ? List.of() : List.copyOf(amortizationSchedule);
        callSchedule = callSchedule == null ? List.of() : List.copyOf(callSchedule);
        if (zSpread == null) {
            zSpread = BigDecimal.ZERO;
        }
        if (!amortizationSchedule.isEmpty()) {
            BigDecimal sum = amortizationSchedule.stream()
                    .map(AmortizationStep::principalFraction)
                    .reduce(BigDecimal.ZERO, BigDecimal::add);
            if (sum.subtract(BigDecimal.ONE).abs().compareTo(new BigDecimal("1e-9")) > 0) {
                throw new IllegalArgumentException(
                        "Amortization principal fractions must sum to 1.0, got " + sum + " for " + bondId);
            }
        }
    }
}
