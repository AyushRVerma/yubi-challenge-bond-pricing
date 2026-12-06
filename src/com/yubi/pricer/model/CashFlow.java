package com.yubi.pricer.model;

import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * Single deterministic bond cash-flow node with full accrual and principal lineage.
 */
public record CashFlow(
        LocalDate accrualStart,
        LocalDate accrualEnd,
        LocalDate paymentDate,
        LocalDate refPeriodStart,
        LocalDate refPeriodEnd,
        BigDecimal couponRate,
        BigDecimal outstandingNotional,
        BigDecimal couponAmount,
        BigDecimal principalAmount,
        BigDecimal totalAmount,
        BigDecimal yearFraction
) {
}
