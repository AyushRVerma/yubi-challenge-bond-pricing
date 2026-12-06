package com.yubi.pricer.model;

import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;

/**
 * Shared high-precision decimal arithmetic constants and transcendental helpers.
 * Uses IEEE 754-2008 decimal128 (34 significant digits, HALF_EVEN) to eliminate
 * binary floating-point drift across financial conventions.
 */
public final class MathPrecision {

    public static final MathContext MC = MathContext.DECIMAL128;
    public static final RoundingMode ROUNDING = RoundingMode.HALF_EVEN;
    public static final BigDecimal ZERO = BigDecimal.ZERO;
    public static final BigDecimal ONE = BigDecimal.ONE;
    public static final BigDecimal TWO = BigDecimal.valueOf(2);
    public static final BigDecimal HUNDRED = BigDecimal.valueOf(100);
    public static final BigDecimal BASIS_POINT = new BigDecimal("0.0001");
    private static final BigDecimal LN2 = new BigDecimal("0.693147180559945309417232121458176568");
    private static final BigDecimal EXP_THRESHOLD = new BigDecimal("1e-35");
    private static final BigDecimal[] INV_INT = new BigDecimal[120];

    static {
        for (int i = 1; i < INV_INT.length; i++) {
            INV_INT[i] = ONE.divide(BigDecimal.valueOf(i), MC);
        }
    }

    private MathPrecision() {
    }

    /**
     * Computes base^exponent for arbitrary real exponents with high precision.
     * Uses exact integer exponentiation when exponent is integral, otherwise exp(exponent * ln(base)).
     */
    public static BigDecimal pow(BigDecimal base, BigDecimal exponent) {
        if (exponent.compareTo(ZERO) == 0) {
            return ONE;
        }
        if (base.compareTo(ZERO) <= 0) {
            throw new IllegalArgumentException("Base must be positive for fractional power: " + base);
        }
        try {
            int intExp = exponent.intValueExact();
            if (intExp >= 0) {
                return base.pow(intExp, MC);
            }
            return ONE.divide(base.pow(-intExp, MC), MC);
        } catch (ArithmeticException ignored) {
            // Fractional exponent: exp(exponent * ln(base))
            return exp(exponent.multiply(ln(base), MC));
        }
    }

    /**
     * High-precision natural logarithm using argument reduction + Halley/Taylor series.
     */
    public static BigDecimal ln(BigDecimal x) {
        if (x.compareTo(ZERO) <= 0) {
            throw new IllegalArgumentException("ln argument must be strictly positive: " + x);
        }
        if (x.compareTo(ONE) == 0) {
            return ZERO;
        }
        // Seed with double precision (~15 digits), then refine via 2 quadratic Newton steps (15 -> 30 -> 60 digits)
        BigDecimal y = BigDecimal.valueOf(Math.log(x.doubleValue()));
        for (int i = 0; i < 2; i++) {
            BigDecimal expY = exp(y);
            BigDecimal correction = x.divide(expY, MC).subtract(ONE, MC);
            y = y.add(correction, MC);
        }
        return y;
    }

    /**
     * High-precision exponential e^x using argument reduction x = k * ln(2) + r, |r| <= ln(2)/2,
     * followed by Taylor series on r using precomputed reciprocals.
     */
    public static BigDecimal exp(BigDecimal x) {
        if (x.compareTo(ZERO) == 0) {
            return ONE;
        }
        int k = (int) Math.rint(x.doubleValue() / LN2.doubleValue());
        BigDecimal r = x.subtract(LN2.multiply(BigDecimal.valueOf(k), MC), MC);

        BigDecimal term = ONE;
        BigDecimal sum = ONE;
        for (int n = 1; n < INV_INT.length; n++) {
            term = term.multiply(r, MC).multiply(INV_INT[n], MC);
            sum = sum.add(term, MC);
            if (term.abs().compareTo(EXP_THRESHOLD) < 0) {
                break;
            }
        }
        if (k == 0) {
            return sum;
        }
        if (k > 0) {
            return sum.multiply(TWO.pow(k, MC), MC);
        }
        return sum.divide(TWO.pow(-k, MC), MC);
    }
}
