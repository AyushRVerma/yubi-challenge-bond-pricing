package com.yubi.pricer.invariants;

import com.yubi.pricer.batch.BatchPricingRunner;
import com.yubi.pricer.calendar.BusinessCalendar;
import com.yubi.pricer.calendar.BusinessDayConvention;
import com.yubi.pricer.curve.InterpolationMethod;
import com.yubi.pricer.curve.YieldCurve;
import com.yubi.pricer.daycount.DayCountConvention;
import com.yubi.pricer.engine.BondPricingEngine;
import com.yubi.pricer.engine.FastPricingResult;
import com.yubi.pricer.engine.PricingResult;
import com.yubi.pricer.engine.YtmSolver;
import com.yubi.pricer.io.SyntheticBondGenerator;
import com.yubi.pricer.model.BondTermSheet;
import com.yubi.pricer.model.CashFlow;
import com.yubi.pricer.model.Frequency;
import com.yubi.pricer.model.MathPrecision;
import com.yubi.pricer.model.StubType;
import com.yubi.pricer.schedule.ScheduleGenerator;
import net.jqwik.api.*;
import net.jqwik.api.constraints.IntRange;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class BondPricingInvariantsTest {

    private static final LocalDate TRADE_DATE = LocalDate.of(2026, 6, 15);
    private static final YieldCurve TEST_CURVE = YieldCurve.fromZeroRates(
            "INV-CURVE",
            TRADE_DATE,
            InterpolationMethod.LOG_LINEAR_DF,
            List.of(
                    YieldCurve.pointFromZeroRate(new BigDecimal("0.5"), new BigDecimal("0.058")),
                    YieldCurve.pointFromZeroRate(new BigDecimal("2.0"), new BigDecimal("0.064")),
                    YieldCurve.pointFromZeroRate(new BigDecimal("5.0"), new BigDecimal("0.069")),
                    YieldCurve.pointFromZeroRate(new BigDecimal("10.0"), new BigDecimal("0.072")),
                    YieldCurve.pointFromZeroRate(new BigDecimal("30.0"), new BigDecimal("0.075"))
            ));

    @Property(tries = 150)
    void cleanDirtyAccruedIdentityAndDualPathParityHold(
            @ForAll @IntRange(min = 1, max = 36) int issueMonthsAgo,
            @ForAll @IntRange(min = 12, max = 180) int termMonths,
            @ForAll @IntRange(min = 0, max = 1200) int couponBps,
            @ForAll Frequency freq,
            @ForAll DayCountConvention dcc,
            @ForAll BusinessDayConvention bdc,
            @ForAll StubType stub) {
        BondTermSheet bond = new BondTermSheet(
                "PROP-BOND",
                TRADE_DATE.minusMonths(issueMonthsAgo),
                TRADE_DATE.plusMonths(termMonths),
                new BigDecimal("1000.00"),
                freq == Frequency.ZERO ? BigDecimal.ZERO : BigDecimal.valueOf(couponBps).divide(BigDecimal.valueOf(10000)),
                freq,
                dcc,
                bdc,
                "WEEKEND_ONLY",
                true,
                stub,
                1,
                0,
                List.of(),
                List.of(),
                List.of(),
                new BigDecimal("0.0050")
        );

        BondPricingEngine engine = new BondPricingEngine();
        List<CashFlow> schedule = ScheduleGenerator.generate(bond);
        PricingResult exact = engine.priceWithSchedule(bond, schedule, TRADE_DATE, TEST_CURVE);
        FastPricingResult fast = engine.priceFast(bond, schedule, TRADE_DATE, TEST_CURVE);

        // Invariant 1: P_dirty == P_clean + AccruedInterest
        BigDecimal identityErr = exact.dirtyPrice()
                .subtract(exact.cleanPrice())
                .subtract(exact.accruedInterest())
                .abs();
        assertTrue(identityErr.compareTo(new BigDecimal("1e-10")) < 0, "Identity error: " + identityErr);

        // Invariant 2: Schedule principal conservation, date monotonicity & valid business-day payment dates
        BusinessCalendar cal = BusinessCalendar.of(bond.calendarId());
        BigDecimal principalSum = schedule.stream().map(CashFlow::principalAmount).reduce(BigDecimal.ZERO, BigDecimal::add);
        assertEquals(0, principalSum.compareTo(bond.faceValue()));
        for (int i = 0; i < schedule.size(); i++) {
            if (bdc != BusinessDayConvention.UNADJUSTED) {
                assertTrue(cal.isBusinessDay(schedule.get(i).paymentDate()),
                        "Payment date must be a business day: " + schedule.get(i).paymentDate());
            }
            if (i > 0) {
                assertTrue(schedule.get(i).accrualEnd().isAfter(schedule.get(i - 1).accrualEnd()));
            }
        }

        // Invariant 3: Exact DECIMAL128 vs Fast Primitive path parity
        double diffPct = Math.abs(exact.dirtyPrice().doubleValue() - fast.dirtyPrice()) * 100.0 / 1000.0;
        assertTrue(diffPct < 1e-7, "Dual-path divergence: " + diffPct);
    }

    @Property(tries = 100)
    void positiveCurveMonotonicityAndPriceYieldMonotonicityHold(
            @ForAll @IntRange(min = 100, max = 1000) int y1Bps,
            @ForAll @IntRange(min = 100, max = 1000) int deltaBps) {
        BigDecimal y1 = BigDecimal.valueOf(y1Bps).divide(BigDecimal.valueOf(10000));
        BigDecimal y2 = y1.add(BigDecimal.valueOf(deltaBps).divide(BigDecimal.valueOf(10000)));

        List<YtmSolver.StreetFlow> flows = new ArrayList<>();
        for (int k = 1; k <= 10; k++) {
            BigDecimal cf = k == 10 ? new BigDecimal("1040") : new BigDecimal("40");
            flows.add(new YtmSolver.StreetFlow(cf, BigDecimal.valueOf(k).subtract(new BigDecimal("0.35")), BigDecimal.valueOf(k * 0.5)));
        }
        BigDecimal p1 = YtmSolver.priceFromYield(flows, y1, 2);
        BigDecimal p2 = YtmSolver.priceFromYield(flows, y2, 2);
        assertTrue(p2.compareTo(p1) < 0, "Higher yield must strictly decrease price");

        // YTM round-trip parity
        BigDecimal solvedY1 = YtmSolver.solveYtm(flows, p1, 2, new BigDecimal("0.05"));
        assertTrue(solvedY1.subtract(y1).abs().compareTo(new BigDecimal("1e-9")) < 0);

        // Positive curve discount factors strictly decreasing in (0, 1]
        BigDecimal dfShort = TEST_CURVE.discountFactor(new BigDecimal("1.5"));
        BigDecimal dfLong = TEST_CURVE.discountFactor(new BigDecimal("8.5"));
        assertTrue(dfShort.compareTo(BigDecimal.ONE) <= 0 && dfLong.compareTo(dfShort) < 0 && dfLong.compareTo(BigDecimal.ZERO) > 0);
    }

    @Test
    void multiThreadedBatchExecutionIsBitForBitDeterministic() {
        List<BondTermSheet> portfolio = SyntheticBondGenerator.generate(1_000, TRADE_DATE, 99L);
        BatchPricingRunner runner = new BatchPricingRunner();

        PricingResult[] sequential = runner.priceBatchExact(portfolio, TRADE_DATE, TEST_CURVE, 1);
        PricingResult[] parallel = runner.priceBatchExact(portfolio, TRADE_DATE, TEST_CURVE, 8);

        assertEquals(sequential.length, parallel.length);
        for (int i = 0; i < sequential.length; i++) {
            assertEquals(sequential[i], parallel[i], "Mismatch at index " + i);
        }
    }
}
