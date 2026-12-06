package com.yubi.pricer.io;

import com.yubi.pricer.calendar.BusinessDayConvention;
import com.yubi.pricer.daycount.DayCountConvention;
import com.yubi.pricer.model.AmortizationStep;
import com.yubi.pricer.model.BondTermSheet;
import com.yubi.pricer.model.CouponStep;
import com.yubi.pricer.model.Frequency;
import com.yubi.pricer.model.StubType;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/**
 * Deterministic synthetic bond generator for out-of-sample stress and throughput benchmarking.
 */
public final class SyntheticBondGenerator {

    private SyntheticBondGenerator() {
    }

    public static List<BondTermSheet> generate(int count, LocalDate baseTradeDate, long seed) {
        Random rng = new Random(seed);
        Frequency[] freqs = {Frequency.ANNUAL, Frequency.SEMI_ANNUAL, Frequency.QUARTERLY, Frequency.MONTHLY, Frequency.ZERO};
        DayCountConvention[] dccs = DayCountConvention.values();
        BusinessDayConvention[] bdcs = BusinessDayConvention.values();
        StubType[] stubs = StubType.values();
        String[] calendars = {"IN_MUMBAI", "US_NY", "TARGET", "WEEKEND_ONLY"};

        List<BondTermSheet> bonds = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            Frequency freq = freqs[rng.nextInt(freqs.length)];
            DayCountConvention dcc = dccs[rng.nextInt(dccs.length)];
            BusinessDayConvention bdc = bdcs[rng.nextInt(bdcs.length)];
            StubType stub = stubs[rng.nextInt(stubs.length)];
            String cal = calendars[rng.nextInt(calendars.length)];

            int issueMonthsAgo = 1 + rng.nextInt(36);
            int termMonths = 12 + rng.nextInt(240);
            LocalDate issueDate = baseTradeDate.minusMonths(issueMonthsAgo);
            LocalDate maturityDate = baseTradeDate.plusMonths(termMonths);
            BigDecimal faceValue = BigDecimal.valueOf(1000L * (1 + rng.nextInt(10)));
            BigDecimal coupon = freq == Frequency.ZERO
                    ? BigDecimal.ZERO
                    : BigDecimal.valueOf(350 + rng.nextInt(700)).divide(BigDecimal.valueOf(10000), 6, RoundingMode.HALF_UP);
            BigDecimal zSpread = BigDecimal.valueOf(rng.nextInt(300))
                    .divide(BigDecimal.valueOf(10000), 6, RoundingMode.HALF_UP);

            List<CouponStep> steps = List.of();
            if (freq != Frequency.ZERO && rng.nextInt(5) == 0) {
                steps = List.of(
                        new CouponStep(issueDate, coupon),
                        new CouponStep(baseTradeDate.plusMonths(termMonths / 2), coupon.add(new BigDecimal("0.0100")))
                );
            }

            List<AmortizationStep> amort = List.of();
            if (freq != Frequency.ZERO && rng.nextInt(6) == 0) {
                amort = List.of(
                        new AmortizationStep(baseTradeDate.plusMonths(Math.max(3, termMonths / 2)), new BigDecimal("0.40")),
                        new AmortizationStep(maturityDate, new BigDecimal("0.60"))
                );
            }

            bonds.add(new BondTermSheet(
                    "SYN-" + String.format("%05d", i),
                    issueDate,
                    maturityDate,
                    faceValue,
                    coupon,
                    freq,
                    dcc,
                    bdc,
                    cal,
                    rng.nextBoolean(),
                    stub,
                    1 + rng.nextInt(2),
                    rng.nextInt(5) == 0 ? 7 : 0,
                    steps,
                    amort,
                    List.of(),
                    zSpread
            ));
        }
        return bonds;
    }
}
