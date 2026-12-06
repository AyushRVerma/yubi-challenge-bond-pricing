package com.yubi.pricer.elasticity;

import java.math.BigDecimal;
import java.util.List;

/**
 * Complete Price Elasticity of Demand & primary issuance clearing report for a bond.
 */
public record ElasticityReport(
        String bondId,
        BigDecimal basePricePct,
        BigDecimal baseYield,
        BigDecimal baseQuantity,
        BigDecimal pointElasticity,
        BigDecimal yieldElasticity,
        BigDecimal marginalProceedsSensitivity,
        String demandRegime,
        BigDecimal clearingPricePct,
        BigDecimal oversubscriptionRatio,
        List<ElasticityPoint> shockLadder
) {
}
