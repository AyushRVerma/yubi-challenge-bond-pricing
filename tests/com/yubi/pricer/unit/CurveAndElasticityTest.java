package com.yubi.pricer.unit;

import com.yubi.pricer.calendar.BusinessDayConvention;
import com.yubi.pricer.curve.InterpolationMethod;
import com.yubi.pricer.curve.ParBondQuote;
import com.yubi.pricer.curve.ParToZeroBootstrapper;
import com.yubi.pricer.curve.YieldCurve;
import com.yubi.pricer.daycount.DayCountConvention;
import com.yubi.pricer.elasticity.DemandBid;
import com.yubi.pricer.elasticity.ElasticityReport;
import com.yubi.pricer.elasticity.PriceElasticityEngine;
import com.yubi.pricer.engine.BondPricingEngine;
import com.yubi.pricer.engine.FastPricingResult;
import com.yubi.pricer.engine.PricingResult;
import com.yubi.pricer.engine.YtmSolver;
import com.yubi.pricer.model.BondTermSheet;
import com.yubi.pricer.model.CallScheduleEntry;
import com.yubi.pricer.model.CashFlow;
import com.yubi.pricer.model.Frequency;
import com.yubi.pricer.model.MathPrecision;
import com.yubi.pricer.model.StubType;
import com.yubi.pricer.schedule.ScheduleGenerator;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class CurveAndElasticityTest {

    @Test
    void parToZeroBootstrapperRepricesEveryParQuoteToHundred() {
        LocalDate valDate = LocalDate.of(2026, 6, 15);
        List<ParBondQuote> quotes = List.of(
                new ParBondQuote(new BigDecimal("0.5"), new BigDecimal("0.0600"), Frequency.SEMI_ANNUAL),
                new ParBondQuote(new BigDecimal("1.0"), new BigDecimal("0.0620"), Frequency.SEMI_ANNUAL),
                new ParBondQuote(new BigDecimal("2.0"), new BigDecimal("0.0650"), Frequency.SEMI_ANNUAL),
                new ParBondQuote(new BigDecimal("5.0"), new BigDecimal("0.0700"), Frequency.SEMI_ANNUAL)
        );
        YieldCurve curve = ParToZeroBootstrapper.bootstrap("TEST-PAR", valDate, InterpolationMethod.LOG_LINEAR_DF, quotes);

        for (ParBondQuote q : quotes) {
            int periods = q.maturityYears().multiply(BigDecimal.valueOf(2)).intValueExact();
            BigDecimal pv = BigDecimal.ZERO;
            BigDecimal c = q.parCouponRate().divide(BigDecimal.valueOf(2), MathPrecision.MC).multiply(MathPrecision.HUNDRED, MathPrecision.MC);
            for (int k = 1; k <= periods; k++) {
                BigDecimal t = BigDecimal.valueOf(k).divide(BigDecimal.valueOf(2), MathPrecision.MC);
                BigDecimal cf = (k == periods) ? c.add(MathPrecision.HUNDRED, MathPrecision.MC) : c;
                pv = pv.add(cf.multiply(curve.discountFactor(t), MathPrecision.MC), MathPrecision.MC);
            }
            assertTrue(pv.subtract(MathPrecision.HUNDRED).abs().compareTo(new BigDecimal("1e-9")) < 0,
                    "Par quote " + q.maturityYears() + "Y repriced to " + pv);
        }
    }

    @Test
    void zSpreadSolverRecoversExactSpread() {
        LocalDate valDate = LocalDate.of(2026, 6, 15);
        YieldCurve curve = YieldCurve.fromZeroRates("FLAT-6", valDate, InterpolationMethod.LOG_LINEAR_DF, List.of(
                YieldCurve.pointFromZeroRate(new BigDecimal("1.0"), new BigDecimal("0.0600")),
                YieldCurve.pointFromZeroRate(new BigDecimal("5.0"), new BigDecimal("0.0600"))
        ));

        BondTermSheet bond = new BondTermSheet(
                "ZSPREAD-TEST",
                LocalDate.of(2026, 6, 15),
                LocalDate.of(2031, 6, 15),
                new BigDecimal("1000.00"),
                new BigDecimal("0.0700"),
                Frequency.SEMI_ANNUAL,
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
                new BigDecimal("0.0125")
        );

        PricingResult priced = new BondPricingEngine().price(bond, valDate, curve);
        List<CashFlow> schedule = ScheduleGenerator.generate(bond);
        List<YtmSolver.StreetFlow> flows = new ArrayList<>();
        for (int i = 0; i < schedule.size(); i++) {
            CashFlow cf = schedule.get(i);
            BigDecimal tYears = BigDecimal.valueOf(ChronoUnit.DAYS.between(valDate, cf.paymentDate()))
                    .divide(new BigDecimal("365.25"), MathPrecision.MC);
            flows.add(new YtmSolver.StreetFlow(cf.totalAmount(), BigDecimal.valueOf(i + 1), tYears));
        }

        BigDecimal recoveredZ = YtmSolver.solveZSpread(flows, curve, priced.dirtyPrice());
        assertTrue(recoveredZ.subtract(new BigDecimal("0.0125")).abs().compareTo(new BigDecimal("1e-9")) < 0,
                "Expected Z-spread 0.0125, got " + recoveredZ);
    }

    @Test
    void priceElasticityEngineComputesClearingAndNegativeElasticity() {
        LocalDate valDate = LocalDate.of(2026, 6, 15);
        YieldCurve curve = YieldCurve.fromZeroRates("FLAT-7", valDate, InterpolationMethod.LOG_LINEAR_DF, List.of(
                YieldCurve.pointFromZeroRate(new BigDecimal("5.0"), new BigDecimal("0.0700"))
        ));
        BondTermSheet bond = new BondTermSheet(
                "ELAST-BOND",
                LocalDate.of(2026, 6, 15),
                LocalDate.of(2031, 6, 15),
                new BigDecimal("1000.00"),
                new BigDecimal("0.0750"),
                Frequency.SEMI_ANNUAL,
                DayCountConvention.THIRTY_360_US,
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
        PricingResult res = new BondPricingEngine().price(bond, valDate, curve);
        List<DemandBid> bids = List.of(
                new DemandBid("B1", new BigDecimal("40"), new BigDecimal("103.00")),
                new DemandBid("B2", new BigDecimal("40"), new BigDecimal("101.50")),
                new DemandBid("B3", new BigDecimal("40"), new BigDecimal("99.50"))
        );

        ElasticityReport report = new PriceElasticityEngine().analyze(
                res, new BigDecimal("100"), new BigDecimal("-1.80"), new BigDecimal("75"), bids);

        assertEquals("ELASTIC", report.demandRegime());
        assertTrue(report.pointElasticity().compareTo(BigDecimal.ZERO) < 0);
        assertTrue(report.yieldElasticity().compareTo(BigDecimal.ZERO) > 0);
        assertEquals(0, report.clearingPricePct().compareTo(new BigDecimal("101.50")));
        // Total bid = 120, target = 75 -> 1.6x oversubscribed
        assertTrue(report.oversubscriptionRatio().subtract(new BigDecimal("1.6")).abs().compareTo(new BigDecimal("1e-9")) < 0);
        // Every shock ladder point must exhibit non-positive arc price elasticity
        report.shockLadder().forEach(pt ->
                assertTrue(pt.arcElasticity().compareTo(BigDecimal.ZERO) <= 0,
                        "Expected non-positive arc elasticity at shock " + pt.shockBps() + ", got " + pt.arcElasticity()));
    }

    @Test
    void callableBondYieldToWorstAndMonotonicCubicDualPathParity() {
        LocalDate valDate = LocalDate.of(2026, 6, 15);
        YieldCurve cubicCurve = YieldCurve.fromZeroRates("CUBIC", valDate, InterpolationMethod.MONOTONIC_CUBIC, List.of(
                YieldCurve.pointFromZeroRate(new BigDecimal("0.5"), new BigDecimal("0.0550")),
                YieldCurve.pointFromZeroRate(new BigDecimal("2.0"), new BigDecimal("0.0600")),
                YieldCurve.pointFromZeroRate(new BigDecimal("5.0"), new BigDecimal("0.0640")),
                YieldCurve.pointFromZeroRate(new BigDecimal("10.0"), new BigDecimal("0.0670"))
        ));
        BondTermSheet callable = new BondTermSheet(
                "CALLABLE-TEST",
                LocalDate.of(2024, 6, 15),
                LocalDate.of(2031, 6, 15),
                new BigDecimal("1000.00"),
                new BigDecimal("0.0850"),
                Frequency.SEMI_ANNUAL,
                DayCountConvention.ACT_ACT_ICMA,
                BusinessDayConvention.UNADJUSTED,
                "NONE",
                false,
                StubType.AUTO_SHORT_FRONT,
                0,
                0,
                List.of(),
                List.of(),
                List.of(
                        new CallScheduleEntry(LocalDate.of(2028, 6, 15), new BigDecimal("101.00")),
                        new CallScheduleEntry(LocalDate.of(2029, 9, 15), new BigDecimal("100.50"))
                ),
                BigDecimal.ZERO
        );
        BondPricingEngine engine = new BondPricingEngine();
        List<CashFlow> schedule = ScheduleGenerator.generate(callable);
        PricingResult exact = engine.priceWithSchedule(callable, schedule, valDate, cubicCurve);
        FastPricingResult fast = engine.priceFast(callable, schedule, valDate, cubicCurve);

        assertTrue(exact.yieldToWorst().compareTo(exact.yieldToMaturity()) < 0,
                "High-coupon callable trading above call price must have YTW < YTM");
        // Verify YTW > 4% (not artificially crushed by extra phantom period)
        assertTrue(exact.yieldToWorst().compareTo(new BigDecimal("0.04")) > 0,
                "Unexpectedly low YTW: " + exact.yieldToWorst());
        double diffPct = Math.abs(exact.dirtyPrice().doubleValue() - fast.dirtyPrice()) * 100.0 / 1000.0;
        assertTrue(diffPct < 1e-7, "MONOTONIC_CUBIC dual-path divergence: " + diffPct);
    }
}
