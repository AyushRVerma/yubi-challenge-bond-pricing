package com.yubi.pricer.unit;

import com.yubi.pricer.calendar.BusinessCalendar;
import com.yubi.pricer.calendar.BusinessDayConvention;
import com.yubi.pricer.daycount.DayCountConvention;
import com.yubi.pricer.model.AmortizationStep;
import com.yubi.pricer.model.BondTermSheet;
import com.yubi.pricer.model.CashFlow;
import com.yubi.pricer.model.CouponStep;
import com.yubi.pricer.model.Frequency;
import com.yubi.pricer.model.MathPrecision;
import com.yubi.pricer.model.StubType;
import com.yubi.pricer.schedule.ScheduleGenerator;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class DayCountAndScheduleTest {

    @Test
    void dayCountAct360AndAct365F() {
        LocalDate d1 = LocalDate.of(2025, 1, 1);
        LocalDate d2 = LocalDate.of(2025, 7, 1); // 181 days
        BigDecimal act360 = DayCountConvention.ACT_360.yearFraction(d1, d2);
        BigDecimal act365 = DayCountConvention.ACT_365F.yearFraction(d1, d2);
        assertEquals(0, act360.compareTo(BigDecimal.valueOf(181).divide(BigDecimal.valueOf(360), MathPrecision.MC)));
        assertEquals(0, act365.compareTo(BigDecimal.valueOf(181).divide(BigDecimal.valueOf(365), MathPrecision.MC)));
    }

    @Test
    void actActIsdaSplitsAcrossLeapAndNonLeapYear() {
        LocalDate start = LocalDate.of(2023, 12, 1);
        LocalDate end = LocalDate.of(2024, 3, 1);
        // 31 days in 2023 (365) + 60 days in 2024 (366, leap year: Jan 31 + Feb 29)
        BigDecimal expected = BigDecimal.valueOf(31).divide(BigDecimal.valueOf(365), MathPrecision.MC)
                .add(BigDecimal.valueOf(60).divide(BigDecimal.valueOf(366), MathPrecision.MC), MathPrecision.MC);
        BigDecimal actual = DayCountConvention.ACT_ACT_ISDA.yearFraction(start, end);
        assertTrue(actual.subtract(expected).abs().compareTo(new BigDecimal("1e-14")) < 0);
    }

    @Test
    void actActIcmaLongStubSplitsQuasiCouponPeriods() {
        // 9-month long front stub ending 2026-06-30 on semi-annual bond
        LocalDate start = LocalDate.of(2025, 9, 30);
        LocalDate end = LocalDate.of(2026, 6, 30);
        LocalDate refStart = LocalDate.of(2025, 12, 31);
        LocalDate refEnd = LocalDate.of(2026, 6, 30);
        BigDecimal alpha = DayCountConvention.ACT_ACT_ICMA.yearFraction(start, end, refStart, refEnd, 2, true);
        // Must strictly exceed 0.50 because 9 months > 1 semi-annual period
        assertTrue(alpha.compareTo(new BigDecimal("0.74")) > 0 && alpha.compareTo(new BigDecimal("0.76")) < 0,
                "Expected ~0.75 for 9m semi-annual long stub, got " + alpha);
    }

    @Test
    void thirty360UsFebruaryEndOfMonthRules() {
        LocalDate feb28 = LocalDate.of(2025, 2, 28);
        LocalDate mar31 = LocalDate.of(2025, 3, 31);
        // Feb 28 (last day of Feb) -> 30, Mar 31 -> 30 => 30 days / 360
        BigDecimal yf = DayCountConvention.THIRTY_360_US.yearFraction(feb28, mar31);
        assertTrue(yf.subtract(new BigDecimal("30").divide(new BigDecimal("360"), MathPrecision.MC)).abs()
                .compareTo(new BigDecimal("1e-12")) < 0);
    }

    @Test
    void modifiedFollowingRollsBackAtMonthBoundary() {
        BusinessCalendar cal = BusinessCalendar.of("WEEKEND_ONLY");
        // 2026-05-31 is Sunday; Monday 2026-06-01 crosses month -> rolls back to Friday 2026-05-29
        LocalDate adjusted = cal.adjust(LocalDate.of(2026, 5, 31), BusinessDayConvention.MODIFIED_FOLLOWING);
        assertEquals(LocalDate.of(2026, 5, 29), adjusted);
    }

    @Test
    void scheduleGeneratorConservesAmortizingPrincipalAndAppliesStepUp() {
        BondTermSheet bond = new BondTermSheet(
                "TEST-AMORT-STEP",
                LocalDate.of(2025, 1, 31),
                LocalDate.of(2027, 1, 31),
                new BigDecimal("1000.00"),
                new BigDecimal("0.0600"),
                Frequency.SEMI_ANNUAL,
                DayCountConvention.THIRTY_360_US,
                BusinessDayConvention.MODIFIED_FOLLOWING,
                "WEEKEND_ONLY",
                true,
                StubType.AUTO_SHORT_FRONT,
                1,
                0,
                List.of(
                        new CouponStep(LocalDate.of(2025, 1, 31), new BigDecimal("0.0600")),
                        new CouponStep(LocalDate.of(2026, 1, 31), new BigDecimal("0.0800"))
                ),
                List.of(
                        new AmortizationStep(LocalDate.of(2026, 1, 31), new BigDecimal("0.50")),
                        new AmortizationStep(LocalDate.of(2027, 1, 31), new BigDecimal("0.50"))
                ),
                List.of(),
                BigDecimal.ZERO
        );

        List<CashFlow> flows = ScheduleGenerator.generate(bond);
        assertEquals(4, flows.size());
        BigDecimal totalPrincipal = flows.stream().map(CashFlow::principalAmount).reduce(BigDecimal.ZERO, BigDecimal::add);
        assertEquals(0, totalPrincipal.compareTo(new BigDecimal("1000.00")));
        assertEquals(0, flows.get(0).couponRate().compareTo(new BigDecimal("0.0600")));
        assertEquals(0, flows.get(2).couponRate().compareTo(new BigDecimal("0.0800")));
        // Remaining notional halved after 2026-01-31 amortization
        assertEquals(0, flows.get(2).outstandingNotional().compareTo(new BigDecimal("500.00")));
    }
}
