package com.yubi.pricer.io;

import com.yubi.pricer.curve.CurvePoint;
import com.yubi.pricer.curve.InterpolationMethod;
import com.yubi.pricer.curve.ParBondQuote;
import com.yubi.pricer.elasticity.DemandBid;
import com.yubi.pricer.model.BondTermSheet;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/**
 * Input schema for evaluation datasets (market curves, bonds, and primary order-book demand).
 */
public record EvaluationPayload(
        LocalDate tradeDate,
        String curveId,
        InterpolationMethod interpolation,
        List<ParBondQuote> parQuotes,
        List<CurvePoint> zeroPoints,
        List<BondTermSheet> bonds,
        ElasticitySpec elasticitySpec
) {
    public record ElasticitySpec(
            String targetBondId,
            BigDecimal baseQuantity,
            BigDecimal parametricElasticity,
            BigDecimal targetIssuanceQuantity,
            List<DemandBid> orderBook
    ) {
    }
}
