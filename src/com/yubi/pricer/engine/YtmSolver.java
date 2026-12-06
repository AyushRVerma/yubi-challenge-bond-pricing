package com.yubi.pricer.engine;

import com.yubi.pricer.curve.YieldCurve;
import com.yubi.pricer.model.MathPrecision;

import java.math.BigDecimal;
import java.util.List;

/**
 * Hybrid Newton-Raphson + Bisection/Brent root solver for Street-Convention YTM
 * and Z-Spread with guaranteed convergence across negative yields and irregular schedules.
 */
public final class YtmSolver {

    private static final BigDecimal TOLERANCE = new BigDecimal("1e-12");
    private static final int MAX_NEWTON_ITERS = 30;
    private static final int MAX_BISECTION_ITERS = 120;

    private YtmSolver() {
    }

    /**
     * Indexed future cash flow aligned to Street-Convention period offset (w + periodOffset).
     */
    public record StreetFlow(BigDecimal amount, BigDecimal exponentYearsPeriods, BigDecimal timeYears) {
    }

    public static BigDecimal priceFromYield(List<StreetFlow> flows, BigDecimal yield, int frequency) {
        if (flows.isEmpty()) {
            return BigDecimal.ZERO;
        }
        BigDecimal freq = BigDecimal.valueOf(Math.max(1, frequency));
        BigDecimal base = MathPrecision.ONE.add(yield.divide(freq, MathPrecision.MC), MathPrecision.MC);
        if (base.compareTo(BigDecimal.ZERO) <= 0) {
            throw new IllegalArgumentException("Yield produces non-positive compounding base: " + yield);
        }
        BigDecimal invBase = MathPrecision.ONE.divide(base, MathPrecision.MC);
        BigDecimal w = flows.get(0).exponentYearsPeriods();
        BigDecimal df = MathPrecision.pow(invBase, w);
        BigDecimal prevExp = w;
        BigDecimal pv = BigDecimal.ZERO;
        for (StreetFlow flow : flows) {
            BigDecimal exp = flow.exponentYearsPeriods();
            BigDecimal delta = exp.subtract(prevExp, MathPrecision.MC);
            if (delta.compareTo(BigDecimal.ZERO) != 0) {
                df = delta.compareTo(BigDecimal.ONE) == 0
                        ? df.multiply(invBase, MathPrecision.MC)
                        : df.multiply(MathPrecision.pow(invBase, delta), MathPrecision.MC);
                prevExp = exp;
            }
            pv = pv.add(flow.amount().multiply(df, MathPrecision.MC), MathPrecision.MC);
        }
        return pv;
    }

    public static BigDecimal solveYtm(
            List<StreetFlow> flows,
            BigDecimal targetDirtyPrice,
            int frequency,
            BigDecimal initialGuess) {
        if (flows.isEmpty() || targetDirtyPrice.compareTo(BigDecimal.ZERO) <= 0) {
            return BigDecimal.ZERO;
        }
        int effectiveFreq = Math.max(1, frequency);
        BigDecimal freq = BigDecimal.valueOf(effectiveFreq);

        // Bracket [lo, hi] where f(y) = price(y) - targetDirtyPrice crosses zero
        BigDecimal lo = new BigDecimal("-0.90");
        BigDecimal hi = new BigDecimal("5.00");
        if (effectiveFreq > 1) {
            lo = new BigDecimal("-0.90").multiply(freq, MathPrecision.MC)
                    .max(new BigDecimal("-0.95"));
        }

        BigDecimal fLo = priceFromYield(flows, lo, effectiveFreq).subtract(targetDirtyPrice, MathPrecision.MC);
        BigDecimal fHi = priceFromYield(flows, hi, effectiveFreq).subtract(targetDirtyPrice, MathPrecision.MC);
        for (int expand = 0; expand < 10 && fLo.signum() * fHi.signum() > 0; expand++) {
            hi = hi.multiply(MathPrecision.TWO, MathPrecision.MC);
            fHi = priceFromYield(flows, hi, effectiveFreq).subtract(targetDirtyPrice, MathPrecision.MC);
        }
        if (fLo.signum() * fHi.signum() > 0) {
            throw new IllegalArgumentException("Unable to bracket YTM for target price " + targetDirtyPrice);
        }

        BigDecimal y = (initialGuess != null && initialGuess.compareTo(lo) > 0 && initialGuess.compareTo(hi) < 0)
                ? initialGuess
                : new BigDecimal("0.05");

        for (int iter = 0; iter < MAX_NEWTON_ITERS; iter++) {
            BigDecimal base = MathPrecision.ONE.add(y.divide(freq, MathPrecision.MC), MathPrecision.MC);
            BigDecimal invBase = MathPrecision.ONE.divide(base, MathPrecision.MC);
            BigDecimal freqBase = freq.multiply(base, MathPrecision.MC);
            BigDecimal w0 = flows.get(0).exponentYearsPeriods();
            BigDecimal df = MathPrecision.pow(invBase, w0);
            BigDecimal prevExp = w0;
            BigDecimal price = BigDecimal.ZERO;
            BigDecimal deriv = BigDecimal.ZERO;
            for (StreetFlow flow : flows) {
                BigDecimal exp = flow.exponentYearsPeriods();
                BigDecimal delta = exp.subtract(prevExp, MathPrecision.MC);
                if (delta.compareTo(BigDecimal.ZERO) != 0) {
                    df = delta.compareTo(BigDecimal.ONE) == 0
                            ? df.multiply(invBase, MathPrecision.MC)
                            : df.multiply(MathPrecision.pow(invBase, delta), MathPrecision.MC);
                    prevExp = exp;
                }
                BigDecimal pv = flow.amount().multiply(df, MathPrecision.MC);
                price = price.add(pv, MathPrecision.MC);
                // d(CF * base^-exp)/dy = -(exp / freq) * PV / base
                deriv = deriv.subtract(
                        exp.multiply(pv, MathPrecision.MC).divide(freqBase, MathPrecision.MC),
                        MathPrecision.MC);
            }
            BigDecimal diff = price.subtract(targetDirtyPrice, MathPrecision.MC);
            if (diff.abs().compareTo(TOLERANCE) <= 0) {
                return y;
            }
            if (diff.signum() == fLo.signum()) {
                lo = y;
                fLo = diff;
            } else {
                hi = y;
                fHi = diff;
            }

            if (deriv.abs().compareTo(new BigDecimal("1e-14")) <= 0) {
                y = lo.add(hi, MathPrecision.MC).divide(MathPrecision.TWO, MathPrecision.MC);
                continue;
            }
            BigDecimal next = y.subtract(diff.divide(deriv, MathPrecision.MC), MathPrecision.MC);
            if (next.compareTo(lo) <= 0 || next.compareTo(hi) >= 0) {
                y = lo.add(hi, MathPrecision.MC).divide(MathPrecision.TWO, MathPrecision.MC);
            } else {
                y = next;
            }
        }

        // Guaranteed bisection fallback
        for (int iter = 0; iter < MAX_BISECTION_ITERS; iter++) {
            BigDecimal mid = lo.add(hi, MathPrecision.MC).divide(MathPrecision.TWO, MathPrecision.MC);
            BigDecimal fMid = priceFromYield(flows, mid, effectiveFreq).subtract(targetDirtyPrice, MathPrecision.MC);
            if (fMid.abs().compareTo(TOLERANCE) <= 0 || hi.subtract(lo, MathPrecision.MC).abs().compareTo(TOLERANCE) <= 0) {
                return mid;
            }
            if (fMid.signum() == fLo.signum()) {
                lo = mid;
                fLo = fMid;
            } else {
                hi = mid;
                fHi = fMid;
            }
        }
        return lo.add(hi, MathPrecision.MC).divide(MathPrecision.TWO, MathPrecision.MC);
    }

    /**
     * Solves constant continuous Z-spread over a benchmark curve for an observed dirty price.
     */
    public static BigDecimal solveZSpread(
            List<StreetFlow> flows,
            YieldCurve curve,
            BigDecimal targetDirtyPrice) {
        if (flows.isEmpty() || targetDirtyPrice.compareTo(BigDecimal.ZERO) <= 0) {
            return BigDecimal.ZERO;
        }
        BigDecimal lo = new BigDecimal("-0.50");
        BigDecimal hi = new BigDecimal("2.00");
        for (int expand = 0; expand < 8 && pvWithZSpread(flows, curve, hi).compareTo(targetDirtyPrice) > 0; expand++) {
            hi = hi.multiply(MathPrecision.TWO, MathPrecision.MC);
        }
        for (int iter = 0; iter < 100; iter++) {
            BigDecimal mid = lo.add(hi, MathPrecision.MC).divide(MathPrecision.TWO, MathPrecision.MC);
            BigDecimal pv = pvWithZSpread(flows, curve, mid);
            BigDecimal diff = pv.subtract(targetDirtyPrice, MathPrecision.MC);
            if (diff.abs().compareTo(TOLERANCE) <= 0 || hi.subtract(lo, MathPrecision.MC).abs().compareTo(TOLERANCE) <= 0) {
                return mid;
            }
            if (diff.compareTo(BigDecimal.ZERO) > 0) {
                lo = mid;
            } else {
                hi = mid;
            }
        }
        return lo.add(hi, MathPrecision.MC).divide(MathPrecision.TWO, MathPrecision.MC);
    }

    private static BigDecimal pvWithZSpread(List<StreetFlow> flows, YieldCurve curve, BigDecimal zSpread) {
        BigDecimal pv = BigDecimal.ZERO;
        for (StreetFlow flow : flows) {
            BigDecimal df = curve.discountFactorWithZSpread(flow.timeYears(), zSpread);
            pv = pv.add(flow.amount().multiply(df, MathPrecision.MC), MathPrecision.MC);
        }
        return pv;
    }

    /**
     * Fast primitive Newton-Raphson + bisection YTM solver for the high-throughput hot path.
     */
    public static double solveYtmFast(double[] amounts, double[] exponents, double targetDirtyPrice, int frequency) {
        if (amounts.length == 0 || targetDirtyPrice <= 0.0) {
            return 0.0;
        }
        int f = Math.max(1, frequency);
        double lo = -0.90;
        double hi = 5.0;
        while (priceFromYieldFast(amounts, exponents, hi, f) > targetDirtyPrice && hi < 1000.0) {
            hi *= 2.0;
        }
        double y = 0.05;
        for (int iter = 0; iter < 25; iter++) {
            double base = 1.0 + y / f;
            double price = 0.0;
            double deriv = 0.0;
            for (int i = 0; i < amounts.length; i++) {
                double df = Math.pow(base, -exponents[i]);
                double pv = amounts[i] * df;
                price += pv;
                deriv -= (exponents[i] / f) * pv / base;
            }
            double diff = price - targetDirtyPrice;
            if (Math.abs(diff) <= 1e-11) {
                return y;
            }
            if (diff > 0) {
                lo = Math.max(lo, y);
            } else {
                hi = Math.min(hi, y);
            }
            if (Math.abs(deriv) <= 1e-14) {
                y = 0.5 * (lo + hi);
            } else {
                double next = y - diff / deriv;
                y = (next <= lo || next >= hi) ? 0.5 * (lo + hi) : next;
            }
        }
        for (int iter = 0; iter < 60; iter++) {
            double mid = 0.5 * (lo + hi);
            double diff = priceFromYieldFast(amounts, exponents, mid, f) - targetDirtyPrice;
            if (Math.abs(diff) <= 1e-11 || (hi - lo) <= 1e-12) {
                return mid;
            }
            if (diff > 0) {
                lo = mid;
            } else {
                hi = mid;
            }
        }
        return 0.5 * (lo + hi);
    }

    private static double priceFromYieldFast(double[] amounts, double[] exponents, double yield, int f) {
        double base = 1.0 + yield / f;
        double pv = 0.0;
        for (int i = 0; i < amounts.length; i++) {
            pv += amounts[i] * Math.pow(base, -exponents[i]);
        }
        return pv;
    }
}
