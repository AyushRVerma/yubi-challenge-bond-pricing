package com.yubi.pricer.curve;

import com.yubi.pricer.model.MathPrecision;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Sequential Par-to-Zero curve bootstrapper solving each vertex zero rate self-consistently
 * under the target interpolation scheme so every benchmark par quote reprices to 100.00 par.
 */
public final class ParToZeroBootstrapper {

    private static final BigDecimal TOLERANCE = new BigDecimal("1e-13");

    private ParToZeroBootstrapper() {
    }

    public static YieldCurve bootstrap(
            String curveId,
            LocalDate valuationDate,
            InterpolationMethod interpolation,
            List<ParBondQuote> quotes) {
        if (quotes == null || quotes.isEmpty()) {
            throw new IllegalArgumentException("At least one par bond quote is required to bootstrap");
        }
        List<ParBondQuote> sorted = quotes.stream()
                .sorted(Comparator.comparing(ParBondQuote::maturityYears))
                .toList();

        List<CurvePoint> bootstrapped = new ArrayList<>(sorted.size());
        for (ParBondQuote quote : sorted) {
            BigDecimal mat = quote.maturityYears();
            // Solve for continuous zero rate r(mat) so par quote reprices to 1.0 under candidate curve
            BigDecimal lo = new BigDecimal("-0.10");
            BigDecimal hi = new BigDecimal("1.00");

            BigDecimal fLo = parPricingError(curveId, valuationDate, interpolation, bootstrapped, quote, lo);
            BigDecimal fHi = parPricingError(curveId, valuationDate, interpolation, bootstrapped, quote, hi);
            if (fLo.signum() * fHi.signum() > 0) {
                throw new IllegalArgumentException("Unable to bracket zero rate for par quote at tenor " + mat);
            }

            BigDecimal solvedRate = quote.parCouponRate();
            for (int iter = 0; iter < 90; iter++) {
                BigDecimal mid = lo.add(hi, MathPrecision.MC).divide(MathPrecision.TWO, MathPrecision.MC);
                BigDecimal fMid = parPricingError(curveId, valuationDate, interpolation, bootstrapped, quote, mid);
                if (fMid.abs().compareTo(TOLERANCE) <= 0 || hi.subtract(lo, MathPrecision.MC).abs().compareTo(TOLERANCE) <= 0) {
                    solvedRate = mid;
                    break;
                }
                if (fMid.signum() == fLo.signum()) {
                    lo = mid;
                    fLo = fMid;
                } else {
                    hi = mid;
                    fHi = fMid;
                }
                solvedRate = mid;
            }
            bootstrapped.add(YieldCurve.pointFromZeroRate(mat, solvedRate));
        }
        return YieldCurve.fromZeroRates(curveId, valuationDate, interpolation, bootstrapped);
    }

    private static BigDecimal parPricingError(
            String curveId,
            LocalDate valuationDate,
            InterpolationMethod interpolation,
            List<CurvePoint> priorPoints,
            ParBondQuote quote,
            BigDecimal candidateZeroRate) {
        List<CurvePoint> candidatePoints = new ArrayList<>(priorPoints.size() + 1);
        candidatePoints.addAll(priorPoints);
        candidatePoints.add(YieldCurve.pointFromZeroRate(quote.maturityYears(), candidateZeroRate));
        YieldCurve candidateCurve = YieldCurve.fromZeroRates(curveId, valuationDate, interpolation, candidatePoints);

        int freq = quote.frequency().periodsPerYear();
        BigDecimal dt = BigDecimal.ONE.divide(BigDecimal.valueOf(freq), MathPrecision.MC);
        BigDecimal coupon = quote.parCouponRate().divide(BigDecimal.valueOf(freq), MathPrecision.MC);

        BigDecimal pv = BigDecimal.ZERO;
        BigDecimal epsilon = new BigDecimal("1e-9");
        BigDecimal t = dt;
        while (t.compareTo(quote.maturityYears().subtract(epsilon, MathPrecision.MC)) < 0) {
            pv = pv.add(coupon.multiply(candidateCurve.discountFactor(t), MathPrecision.MC), MathPrecision.MC);
            t = t.add(dt, MathPrecision.MC);
        }
        pv = pv.add(MathPrecision.ONE.add(coupon, MathPrecision.MC)
                .multiply(candidateCurve.discountFactor(quote.maturityYears()), MathPrecision.MC), MathPrecision.MC);
        return pv.subtract(MathPrecision.ONE, MathPrecision.MC);
    }
}
