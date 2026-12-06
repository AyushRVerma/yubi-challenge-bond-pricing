package com.yubi.pricer.elasticity;

import java.math.BigDecimal;

/**
 * Institutional investor bid in a primary issuance / secondary demand book.
 */
public record DemandBid(String investorId, BigDecimal quantity, BigDecimal limitPricePct) {
    public DemandBid {
        if (investorId == null || investorId.isBlank()) {
            throw new IllegalArgumentException("investorId must not be blank");
        }
        if (quantity == null || quantity.compareTo(BigDecimal.ZERO) <= 0) {
            throw new IllegalArgumentException("Bid quantity must be positive: " + quantity);
        }
        if (limitPricePct == null || limitPricePct.compareTo(BigDecimal.ZERO) <= 0) {
            throw new IllegalArgumentException("limitPricePct must be positive: " + limitPricePct);
        }
    }
}
