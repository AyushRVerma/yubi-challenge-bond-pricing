package com.yubi.pricer.curve;

import com.yubi.pricer.model.MathPrecision;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;

/**
 * Immutable zero/discount yield curve supporting linear zero, log-linear discount factor,
 * and Fritsch-Carlson monotonic cubic interpolation with deterministic flat extrapolation.
 */
public final class YieldCurve {

    private final String curveId;
    private final LocalDate valuationDate;
    private final InterpolationMethod interpolation;
    private final BigDecimal[] tenors;
    private final BigDecimal[] zeroRates;
    private final BigDecimal[] discountFactors;
    private final BigDecimal[] lnDiscountFactors;
    private final double[] tenorsD;
    private final double[] zeroRatesD;
    private final double[] lnDfD;
    private final double[] cubicSlopes;

    private YieldCurve(
            String curveId,
            LocalDate valuationDate,
            InterpolationMethod interpolation,
            List<CurvePoint> sortedPoints) {
        this.curveId = curveId;
        this.valuationDate = valuationDate;
        this.interpolation = interpolation == null ? InterpolationMethod.LOG_LINEAR_DF : interpolation;
        int n = sortedPoints.size();
        this.tenors = new BigDecimal[n];
        this.zeroRates = new BigDecimal[n];
        this.discountFactors = new BigDecimal[n];
        this.lnDiscountFactors = new BigDecimal[n];
        this.tenorsD = new double[n];
        this.zeroRatesD = new double[n];
        this.lnDfD = new double[n];

        for (int i = 0; i < n; i++) {
            CurvePoint pt = sortedPoints.get(i);
            if (i > 0 && pt.tenorYears().compareTo(this.tenors[i - 1]) <= 0) {
                throw new IllegalArgumentException("Curve tenors must be strictly increasing; duplicate/inverted at " + pt.tenorYears());
            }
            this.tenors[i] = pt.tenorYears();
            this.zeroRates[i] = pt.zeroRate();
            this.discountFactors[i] = pt.discountFactor();
            this.lnDiscountFactors[i] = MathPrecision.ln(pt.discountFactor());
            this.tenorsD[i] = pt.tenorYears().doubleValue();
            this.zeroRatesD[i] = pt.zeroRate().doubleValue();
            this.lnDfD[i] = Math.log(pt.discountFactor().doubleValue());
        }
        this.cubicSlopes = n >= 3 ? computeFritschCarlsonSlopes(this.tenorsD, this.zeroRatesD) : new double[0];
    }

    public static YieldCurve fromZeroRates(
            String curveId,
            LocalDate valuationDate,
            InterpolationMethod interpolation,
            List<CurvePoint> points) {
        if (points == null || points.isEmpty()) {
            throw new IllegalArgumentException("YieldCurve requires at least one point");
        }
        List<CurvePoint> sorted = points.stream()
                .sorted(Comparator.comparing(CurvePoint::tenorYears))
                .toList();
        return new YieldCurve(curveId, valuationDate, interpolation, sorted);
    }

    public static CurvePoint pointFromZeroRate(BigDecimal tenorYears, BigDecimal continuousZeroRate) {
        BigDecimal df = MathPrecision.exp(continuousZeroRate.negate().multiply(tenorYears, MathPrecision.MC));
        return new CurvePoint(tenorYears, continuousZeroRate, df);
    }

    public static CurvePoint pointFromDiscountFactor(BigDecimal tenorYears, BigDecimal df) {
        BigDecimal zero = tenorYears.compareTo(BigDecimal.ZERO) == 0
                ? BigDecimal.ZERO
                : MathPrecision.ln(df).negate().divide(tenorYears, MathPrecision.MC);
        return new CurvePoint(tenorYears, zero, df);
    }

    public String curveId() {
        return curveId;
    }

    public LocalDate valuationDate() {
        return valuationDate;
    }

    public InterpolationMethod interpolation() {
        return interpolation;
    }

    public int size() {
        return tenors.length;
    }

    public BigDecimal discountFactor(BigDecimal t) {
        if (t.compareTo(BigDecimal.ZERO) <= 0) {
            return BigDecimal.ONE;
        }
        return switch (interpolation) {
            case LOG_LINEAR_DF -> MathPrecision.exp(interpolateLogDf(t));
            case LINEAR_ZERO -> MathPrecision.exp(interpolateLinear(tenors, zeroRates, t).negate().multiply(t, MathPrecision.MC));
            case MONOTONIC_CUBIC -> MathPrecision.exp(interpolateMonotonicCubicZero(t).negate().multiply(t, MathPrecision.MC));
        };
    }

    public BigDecimal discountFactorWithZSpread(BigDecimal t, BigDecimal zSpread) {
        BigDecimal baseDf = discountFactor(t);
        if (zSpread == null || zSpread.compareTo(BigDecimal.ZERO) == 0 || t.compareTo(BigDecimal.ZERO) <= 0) {
            return baseDf;
        }
        return baseDf.multiply(MathPrecision.exp(zSpread.negate().multiply(t, MathPrecision.MC)), MathPrecision.MC);
    }

    public BigDecimal zeroRate(BigDecimal t) {
        if (t.compareTo(BigDecimal.ZERO) <= 0) {
            return zeroRates[0];
        }
        return switch (interpolation) {
            case LINEAR_ZERO -> interpolateLinear(tenors, zeroRates, t);
            case MONOTONIC_CUBIC -> interpolateMonotonicCubicZero(t);
            case LOG_LINEAR_DF -> MathPrecision.ln(discountFactor(t)).negate().divide(t, MathPrecision.MC);
        };
    }

    /**
     * Zero-allocation fast-path discount factor evaluation for high-throughput batch runs.
     */
    public double discountFactorFast(double t, double zSpread) {
        if (t <= 0.0) {
            return 1.0;
        }
        double df;
        if (interpolation == InterpolationMethod.LOG_LINEAR_DF) {
            df = Math.exp(interpolateLinearFast(tenorsD, lnDfD, t, true));
        } else if (interpolation == InterpolationMethod.MONOTONIC_CUBIC && tenorsD.length >= 3) {
            double r = interpolateMonotonicCubicZeroFast(t);
            df = Math.exp(-r * t);
        } else {
            double r = interpolateLinearFast(tenorsD, zeroRatesD, t, false);
            df = Math.exp(-r * t);
        }
        return zSpread == 0.0 ? df : df * Math.exp(-zSpread * t);
    }

    private BigDecimal interpolateLogDf(BigDecimal t) {
        int n = tenors.length;
        if (t.compareTo(tenors[0]) <= 0) {
            if (tenors[0].compareTo(BigDecimal.ZERO) == 0) {
                return lnDiscountFactors[0];
            }
            return lnDiscountFactors[0].multiply(t, MathPrecision.MC).divide(tenors[0], MathPrecision.MC);
        }
        if (t.compareTo(tenors[n - 1]) >= 0) {
            // Flat zero rate extrapolation beyond final tenor
            return zeroRates[n - 1].negate().multiply(t, MathPrecision.MC);
        }
        int idx = findSegment(t);
        BigDecimal t0 = tenors[idx];
        BigDecimal t1 = tenors[idx + 1];
        BigDecimal w = t.subtract(t0, MathPrecision.MC).divide(t1.subtract(t0, MathPrecision.MC), MathPrecision.MC);
        return lnDiscountFactors[idx].add(
                lnDiscountFactors[idx + 1].subtract(lnDiscountFactors[idx], MathPrecision.MC).multiply(w, MathPrecision.MC),
                MathPrecision.MC);
    }

    private BigDecimal interpolateLinear(BigDecimal[] x, BigDecimal[] y, BigDecimal target) {
        int n = x.length;
        if (target.compareTo(x[0]) <= 0) {
            return y[0];
        }
        if (target.compareTo(x[n - 1]) >= 0) {
            return y[n - 1];
        }
        int idx = findSegment(target);
        BigDecimal w = target.subtract(x[idx], MathPrecision.MC)
                .divide(x[idx + 1].subtract(x[idx], MathPrecision.MC), MathPrecision.MC);
        return y[idx].add(y[idx + 1].subtract(y[idx], MathPrecision.MC).multiply(w, MathPrecision.MC), MathPrecision.MC);
    }

    private BigDecimal interpolateMonotonicCubicZero(BigDecimal t) {
        int n = tenors.length;
        if (n < 3) {
            return interpolateLinear(tenors, zeroRates, t);
        }
        if (t.compareTo(tenors[0]) <= 0) {
            return zeroRates[0];
        }
        if (t.compareTo(tenors[n - 1]) >= 0) {
            return zeroRates[n - 1];
        }
        return BigDecimal.valueOf(interpolateMonotonicCubicZeroFast(t.doubleValue()));
    }

    private double interpolateMonotonicCubicZeroFast(double t) {
        int n = tenorsD.length;
        if (t <= tenorsD[0]) {
            return zeroRatesD[0];
        }
        if (t >= tenorsD[n - 1]) {
            return zeroRatesD[n - 1];
        }
        int lo = 0;
        int hi = n - 1;
        while (hi - lo > 1) {
            int mid = (lo + hi) >>> 1;
            if (tenorsD[mid] <= t) {
                lo = mid;
            } else {
                hi = mid;
            }
        }
        double h = tenorsD[lo + 1] - tenorsD[lo];
        double s = (t - tenorsD[lo]) / h;
        double s2 = s * s;
        double s3 = s2 * s;
        return (2 * s3 - 3 * s2 + 1) * zeroRatesD[lo]
                + (s3 - 2 * s2 + s) * h * cubicSlopes[lo]
                + (-2 * s3 + 3 * s2) * zeroRatesD[lo + 1]
                + (s3 - s2) * h * cubicSlopes[lo + 1];
    }

    private static double[] computeFritschCarlsonSlopes(double[] tenorsD, double[] zeroRatesD) {
        int n = tenorsD.length;
        double[] secant = new double[n - 1];
        for (int i = 0; i < n - 1; i++) {
            secant[i] = (zeroRatesD[i + 1] - zeroRatesD[i]) / (tenorsD[i + 1] - tenorsD[i]);
        }
        double[] m = new double[n];
        m[0] = secant[0];
        m[n - 1] = secant[n - 2];
        for (int i = 1; i < n - 1; i++) {
            if (secant[i - 1] * secant[i] <= 0.0) {
                m[i] = 0.0;
            } else {
                m[i] = 0.5 * (secant[i - 1] + secant[i]);
            }
        }
        for (int i = 0; i < n - 1; i++) {
            if (secant[i] == 0.0) {
                m[i] = 0.0;
                m[i + 1] = 0.0;
            } else {
                double a = m[i] / secant[i];
                double b = m[i + 1] / secant[i];
                double sumSq = a * a + b * b;
                if (sumSq > 9.0) {
                    double tau = 3.0 / Math.sqrt(sumSq);
                    m[i] = tau * a * secant[i];
                    m[i + 1] = tau * b * secant[i];
                }
            }
        }
        return m;
    }

    private int findSegment(BigDecimal target) {
        int idx = Arrays.binarySearch(tenors, target);
        if (idx >= 0) {
            return Math.min(idx, tenors.length - 2);
        }
        int insertionPoint = -idx - 1;
        return Math.max(0, Math.min(insertionPoint - 1, tenors.length - 2));
    }

    private double interpolateLinearFast(double[] x, double[] y, double target, boolean isLogDf) {
        int n = x.length;
        if (target <= x[0]) {
            if (isLogDf && x[0] > 0.0) {
                return y[0] * (target / x[0]);
            }
            return y[0];
        }
        if (target >= x[n - 1]) {
            return isLogDf ? -zeroRatesD[n - 1] * target : y[n - 1];
        }
        int lo = 0;
        int hi = n - 1;
        while (hi - lo > 1) {
            int mid = (lo + hi) >>> 1;
            if (x[mid] <= target) {
                lo = mid;
            } else {
                hi = mid;
            }
        }
        double w = (target - x[lo]) / (x[lo + 1] - x[lo]);
        return y[lo] + (y[lo + 1] - y[lo]) * w;
    }
}
