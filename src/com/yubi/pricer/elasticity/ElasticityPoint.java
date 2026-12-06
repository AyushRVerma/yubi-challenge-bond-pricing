package com.yubi.pricer.elasticity;

import java.math.BigDecimal;

/**
 * Single yield/price shock point along a bond's demand sensitivity ladder.
 */
public record ElasticityPoint(
        BigDecimal shockBps,
        BigDecimal pricePct,
        BigDecimal yield,
        BigDecimal quantity,
        BigDecimal arcElasticity,
        BigDecimal proceeds
) {
}
