package com.yubi.pricer.edge;

import com.yubi.pricer.calendar.BusinessDayConvention;
import com.yubi.pricer.curve.CurvePoint;
import com.yubi.pricer.curve.InterpolationMethod;
import com.yubi.pricer.curve.YieldCurve;
import com.yubi.pricer.daycount.DayCountConvention;
import com.yubi.pricer.engine.BondPricingEngine;
import com.yubi.pricer.engine.PricingResult;
import com.yubi.pricer.model.BondTermSheet;
import com.yubi.pricer.model.Frequency;
import com.yubi.pricer.model.StubType;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class AdversarialEdgeCasesTest {

    @Test
    void negativeYieldEnvironmentPricesAboveParAndSolvesNegativeYtm() {
        LocalDate valDate = LocalDate.of(2026, 6, 15);
        YieldCurve negCurve = YieldCurve.fromZeroRates("NEG-EURO", valDate, InterpolationMethod.LINEAR_ZERO, List.of(
                YieldCurve.pointFromZeroRate(new BigDecimal("1.0"), new BigDecimal("-0.0150")),
                YieldCurve.pointFromZeroRate(new BigDecimal("10.0"), new BigDecimal("-0.0120"))
        ));
        BondTermSheet bond = new BondTermSheet(
                "NEG-YIELD-BOND",
                LocalDate.of(2026, 6, 15),
                LocalDate.of(2031, 6, 15),
                new BigDecimal("1000.00"),
                new BigDecimal("0.0100"),
                Frequency.ANNUAL,
                DayCountConvention.ACT_ACT_ISDA,
                BusinessDayConvention.UNADJUSTED,
                "NONE",
                false,
                StubType.AUTO_SHORT_FRONT,
                0,
                0,
                List.of(),
                List.of(),
                List.of(),
                BigDecimal.ZERO
        );
        PricingResult res = new BondPricingEngine().price(bond, valDate, negCurve);
        assertTrue(res.cleanPricePct().compareTo(new BigDecimal("100")) > 0);
        assertTrue(res.yieldToMaturity().compareTo(BigDecimal.ZERO) < 0,
                "Expected negative YTM, got " + res.yieldToMaturity());
    }

    @Test
    void exDividendWindowProducesNegativeAccruedInterest() {
        LocalDate tradeDate = LocalDate.of(2026, 6, 15);
        YieldCurve curve = YieldCurve.fromZeroRates("FLAT-6", tradeDate, InterpolationMethod.LOG_LINEAR_DF, List.of(
                YieldCurve.pointFromZeroRate(new BigDecimal("5.0"), new BigDecimal("0.0600"))
        ));
        BondTermSheet exDivBond = new BondTermSheet(
                "EXDIV-EDGE",
                LocalDate.of(2023, 6, 20),
                LocalDate.of(2028, 6, 20),
                new BigDecimal("1000.00"),
                new BigDecimal("0.0800"),
                Frequency.SEMI_ANNUAL,
                DayCountConvention.ACT_365F,
                BusinessDayConvention.UNADJUSTED,
                "NONE",
                false,
                StubType.AUTO_SHORT_FRONT,
                1,
                7,
                List.of(),
                List.of(),
                List.of(),
                BigDecimal.ZERO
        );

        PricingResult res = new BondPricingEngine().price(exDivBond, tradeDate, curve);
        assertTrue(res.exDividend());
        assertTrue(res.accruedInterest().compareTo(BigDecimal.ZERO) < 0,
                "Ex-dividend accrued interest must be negative, got " + res.accruedInterest());
        assertTrue(res.cleanPrice().compareTo(res.dirtyPrice()) > 0);
    }

    @Test
    void centuryBond100YearMaturityConvergesCleanly() {
        LocalDate valDate = LocalDate.of(2026, 6, 15);
        YieldCurve curve = YieldCurve.fromZeroRates("CENTURY", valDate, InterpolationMethod.LOG_LINEAR_DF, List.of(
                YieldCurve.pointFromZeroRate(new BigDecimal("1.0"), new BigDecimal("0.055")),
                YieldCurve.pointFromZeroRate(new BigDecimal("30.0"), new BigDecimal("0.065")),
                YieldCurve.pointFromZeroRate(new BigDecimal("100.0"), new BigDecimal("0.068"))
        ));
        BondTermSheet century = new BondTermSheet(
                "CENTURY-2126",
                LocalDate.of(2026, 6, 15),
                LocalDate.of(2126, 6, 15),
                new BigDecimal("1000.00"),
                new BigDecimal("0.0700"),
                Frequency.SEMI_ANNUAL,
                DayCountConvention.THIRTY_360_US,
                BusinessDayConvention.MODIFIED_FOLLOWING,
                "WEEKEND_ONLY",
                true,
                StubType.AUTO_SHORT_FRONT,
                0,
                0,
                List.of(),
                List.of(),
                List.of(),
                BigDecimal.ZERO
        );
        PricingResult res = new BondPricingEngine().price(century, valDate, curve);
        assertEquals(200, res.futureCashFlowCount());
        assertTrue(res.yieldToMaturity().compareTo(BigDecimal.ZERO) > 0);
        assertTrue(res.convexity().compareTo(BigDecimal.ZERO) > 0);
    }

    @Test
    void maturedBondReturnsZeroCleanly() {
        LocalDate maturity = LocalDate.of(2026, 6, 15);
        YieldCurve curve = YieldCurve.fromZeroRates("FLAT", maturity, InterpolationMethod.LINEAR_ZERO, List.of(
                YieldCurve.pointFromZeroRate(new BigDecimal("1.0"), new BigDecimal("0.05"))
        ));
        BondTermSheet bond = new BondTermSheet(
                "MATURED",
                LocalDate.of(2021, 6, 15),
                maturity,
                new BigDecimal("1000"),
                new BigDecimal("0.06"),
                Frequency.ANNUAL,
                DayCountConvention.ACT_365F,
                BusinessDayConvention.UNADJUSTED,
                "NONE",
                false,
                StubType.AUTO_SHORT_FRONT,
                0,
                0,
                List.of(),
                List.of(),
                List.of(),
                BigDecimal.ZERO
        );
        PricingResult res = new BondPricingEngine().price(bond, maturity, curve);
        assertEquals(0, res.dirtyPrice().compareTo(BigDecimal.ZERO));
        assertEquals(0, res.futureCashFlowCount());
    }

    @Test
    void invalidInputsFailFast() {
        assertThrows(IllegalArgumentException.class, () -> YieldCurve.fromZeroRates(
                "DUP-TENOR",
                LocalDate.of(2026, 6, 15),
                InterpolationMethod.LOG_LINEAR_DF,
                List.of(
                        new CurvePoint(BigDecimal.ONE, new BigDecimal("0.05"), new BigDecimal("0.95")),
                        new CurvePoint(BigDecimal.ONE, new BigDecimal("0.06"), new BigDecimal("0.94"))
                )));
        assertThrows(IllegalArgumentException.class, () -> new BondTermSheet(
                "BAD-DATES",
                LocalDate.of(2030, 1, 1),
                LocalDate.of(2025, 1, 1),
                new BigDecimal("1000"),
                new BigDecimal("0.05"),
                Frequency.ANNUAL,
                DayCountConvention.ACT_365F,
                BusinessDayConvention.FOLLOWING,
                "NONE",
                false,
                StubType.AUTO_SHORT_FRONT,
                0,
                0,
                List.of(),
                List.of(),
                List.of(),
                BigDecimal.ZERO
        ));
    }
}
