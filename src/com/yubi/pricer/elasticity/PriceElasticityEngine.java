package com.yubi.pricer.elasticity;

import com.yubi.pricer.engine.PricingResult;
import com.yubi.pricer.model.MathPrecision;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Computes institutional Price Elasticity of Demand (point, arc, yield-duality),
 * issuer proceeds sensitivity, and order-book clearing prices.
 */
public final class PriceElasticityEngine {

    private static final int[] DEFAULT_SHOCK_BPS = {-50, -25, -10, -5, 0, 5, 10, 25, 50};

    /**
     * Evaluates parametric constant-elasticity demand combined with optional institutional order book.
     */
    public ElasticityReport analyze(
            PricingResult pricing,
            BigDecimal baseQuantity,
            BigDecimal parametricElasticity,
            BigDecimal targetIssuanceQuantity,
            List<DemandBid> orderBook) {
        if (pricing == null || baseQuantity == null || baseQuantity.compareTo(BigDecimal.ZERO) <= 0) {
            throw new IllegalArgumentException("Valid pricing result and positive baseQuantity are required");
        }
        if (parametricElasticity == null) {
            throw new IllegalArgumentException("parametricElasticity must not be null");
        }

        BigDecimal p0 = pricing.cleanPricePct();
        BigDecimal y0 = pricing.yieldToMaturity();
        BigDecimal modDur = pricing.modifiedDuration();
        BigDecimal conv = pricing.convexity();

        // Point elasticity at base price & yield duality: eps_y = -eps_d * D_mod * y
        BigDecimal epsD = parametricElasticity;
        BigDecimal epsY = epsD.negate()
                .multiply(modDur, MathPrecision.MC)
                .multiply(y0, MathPrecision.MC);

        // d(P * Q)/dP = Q * (1 + eps_d)
        BigDecimal marginalProceeds = baseQuantity.multiply(
                MathPrecision.ONE.add(epsD, MathPrecision.MC), MathPrecision.MC);

        BigDecimal absEps = epsD.abs();
        String regime;
        if (absEps.subtract(MathPrecision.ONE).abs().compareTo(new BigDecimal("0.01")) <= 0) {
            regime = "UNIT_ELASTIC";
        } else if (absEps.compareTo(MathPrecision.ONE) > 0) {
            regime = "ELASTIC";
        } else {
            regime = "INELASTIC";
        }

        ClearingOutcome clearing = computeClearing(p0, targetIssuanceQuantity, orderBook);
        boolean hasOrderBook = orderBook != null && !orderBook.isEmpty();
        BigDecimal effectiveBaseQty = hasOrderBook
                ? cumulativeDemandAtPrice(orderBook, p0)
                : baseQuantity;

        List<ElasticityPoint> ladder = new ArrayList<>(DEFAULT_SHOCK_BPS.length);
        for (int bps : DEFAULT_SHOCK_BPS) {
            BigDecimal shockBps = BigDecimal.valueOf(bps);
            BigDecimal dy = shockBps.multiply(MathPrecision.BASIS_POINT, MathPrecision.MC);
            BigDecimal shockedYield = y0.add(dy, MathPrecision.MC);

            // Second-order Taylor price response: dP/P = -D_mod * dy + 0.5 * Conv * dy^2
            BigDecimal relChange = modDur.negate().multiply(dy, MathPrecision.MC)
                    .add(new BigDecimal("0.5").multiply(conv, MathPrecision.MC).multiply(dy.multiply(dy, MathPrecision.MC), MathPrecision.MC),
                            MathPrecision.MC);
            BigDecimal shockedPrice = p0.multiply(MathPrecision.ONE.add(relChange, MathPrecision.MC), MathPrecision.MC);
            if (shockedPrice.compareTo(new BigDecimal("0.01")) < 0) {
                shockedPrice = new BigDecimal("0.01");
            }

            BigDecimal shockedQty;
            if (hasOrderBook) {
                shockedQty = cumulativeDemandAtPrice(orderBook, shockedPrice);
            } else {
                // Q(P) = Q0 * (P / P0)^eps_d
                BigDecimal ratio = shockedPrice.divide(p0, MathPrecision.MC);
                shockedQty = effectiveBaseQty.multiply(MathPrecision.pow(ratio, epsD), MathPrecision.MC);
            }

            BigDecimal arcEps = bps == 0
                    ? epsD
                    : computeArcElasticity(p0, effectiveBaseQty, shockedPrice, shockedQty);
            BigDecimal proceeds = shockedPrice
                    .divide(MathPrecision.HUNDRED, MathPrecision.MC)
                    .multiply(shockedQty, MathPrecision.MC);

            ladder.add(new ElasticityPoint(shockBps, shockedPrice, shockedYield, shockedQty, arcEps, proceeds));
        }

        return new ElasticityReport(
                pricing.bondId(),
                p0,
                y0,
                effectiveBaseQty,
                epsD,
                epsY,
                marginalProceeds,
                regime,
                clearing.clearingPricePct(),
                clearing.oversubscriptionRatio(),
                List.copyOf(ladder)
        );
    }

    public static BigDecimal computeArcElasticity(
            BigDecimal p1, BigDecimal q1, BigDecimal p2, BigDecimal q2) {
        BigDecimal sumQ = q1.add(q2, MathPrecision.MC);
        BigDecimal sumP = p1.add(p2, MathPrecision.MC);
        if (sumQ.compareTo(BigDecimal.ZERO) == 0 || sumP.compareTo(BigDecimal.ZERO) == 0) {
            return BigDecimal.ZERO;
        }
        BigDecimal pctQ = q2.subtract(q1, MathPrecision.MC)
                .divide(sumQ.divide(MathPrecision.TWO, MathPrecision.MC), MathPrecision.MC);
        BigDecimal pctP = p2.subtract(p1, MathPrecision.MC)
                .divide(sumP.divide(MathPrecision.TWO, MathPrecision.MC), MathPrecision.MC);
        if (pctP.compareTo(BigDecimal.ZERO) == 0) {
            return BigDecimal.ZERO;
        }
        return pctQ.divide(pctP, MathPrecision.MC);
    }

    private record ClearingOutcome(BigDecimal clearingPricePct, BigDecimal oversubscriptionRatio) {
    }

    private static ClearingOutcome computeClearing(
            BigDecimal fallbackPricePct,
            BigDecimal targetIssuanceQuantity,
            List<DemandBid> orderBook) {
        if (orderBook == null || orderBook.isEmpty()
                || targetIssuanceQuantity == null
                || targetIssuanceQuantity.compareTo(BigDecimal.ZERO) <= 0) {
            return new ClearingOutcome(fallbackPricePct, BigDecimal.ONE);
        }
        List<DemandBid> sorted = orderBook.stream()
                .sorted(Comparator.comparing(DemandBid::limitPricePct).reversed())
                .toList();

        BigDecimal totalDemand = BigDecimal.ZERO;
        BigDecimal cumulative = BigDecimal.ZERO;
        BigDecimal clearingPrice = sorted.get(sorted.size() - 1).limitPricePct();
        boolean cleared = false;

        for (DemandBid bid : sorted) {
            totalDemand = totalDemand.add(bid.quantity(), MathPrecision.MC);
            cumulative = cumulative.add(bid.quantity(), MathPrecision.MC);
            if (!cleared && cumulative.compareTo(targetIssuanceQuantity) >= 0) {
                clearingPrice = bid.limitPricePct();
                cleared = true;
            }
        }
        BigDecimal oversub = totalDemand.divide(targetIssuanceQuantity, MathPrecision.MC);
        return new ClearingOutcome(clearingPrice, oversub);
    }

    private static BigDecimal cumulativeDemandAtPrice(List<DemandBid> orderBook, BigDecimal pricePct) {
        BigDecimal total = BigDecimal.ZERO;
        for (DemandBid bid : orderBook) {
            if (bid.limitPricePct().compareTo(pricePct) >= 0) {
                total = total.add(bid.quantity(), MathPrecision.MC);
            }
        }
        return total;
    }
}
