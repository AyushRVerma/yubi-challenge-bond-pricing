package com.yubi.pricer.schedule;

import com.yubi.pricer.calendar.BusinessCalendar;
import com.yubi.pricer.model.AmortizationStep;
import com.yubi.pricer.model.BondTermSheet;
import com.yubi.pricer.model.CashFlow;
import com.yubi.pricer.model.CouponStep;
import com.yubi.pricer.model.Frequency;
import com.yubi.pricer.model.MathPrecision;
import com.yubi.pricer.model.StubType;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

/**
 * Deterministic cash-flow schedule builder supporting front/back short & long stubs,
 * End-of-Month (EOM) preservation, business-day rolls, step-up coupons, and amortization.
 */
public final class ScheduleGenerator {

    private ScheduleGenerator() {
    }

    public static List<CashFlow> generate(BondTermSheet bond) {
        BusinessCalendar calendar = BusinessCalendar.of(bond.calendarId());
        if (bond.frequency() == Frequency.ZERO) {
            LocalDate paymentDate = calendar.adjust(bond.maturityDate(), bond.businessDayConvention());
            BigDecimal yf = bond.dayCount().yearFraction(
                    bond.issueDate(), bond.maturityDate(), bond.issueDate(), bond.maturityDate(), 1, bond.endOfMonth());
            return List.of(new CashFlow(
                    bond.issueDate(),
                    bond.maturityDate(),
                    paymentDate,
                    bond.issueDate(),
                    bond.maturityDate(),
                    BigDecimal.ZERO,
                    bond.faceValue(),
                    BigDecimal.ZERO,
                    bond.faceValue(),
                    bond.faceValue(),
                    yf
            ));
        }

        List<LocalDate> unadjustedDates = buildUnadjustedDates(bond);
        List<CouponStep> sortedSteps = bond.couponSteps().stream()
                .sorted(Comparator.comparing(CouponStep::effectiveDate))
                .toList();
        List<AmortizationStep> sortedAmort = bond.amortizationSchedule().stream()
                .sorted(Comparator.comparing(AmortizationStep::paymentDate))
                .toList();

        boolean forwardStub = bond.stubType() == StubType.SHORT_BACK || bond.stubType() == StubType.LONG_BACK;
        int monthsPerPeriod = bond.frequency().monthsPerPeriod();
        boolean preserveEom = bond.endOfMonth() && BusinessCalendar.isEndOfMonth(
                forwardStub ? bond.issueDate() : bond.maturityDate());

        BigDecimal remainingPrincipal = bond.faceValue();
        int amortCursor = 0;
        int periodCount = unadjustedDates.size() - 1;
        List<CashFlow> flows = new ArrayList<>(periodCount);

        for (int i = 0; i < periodCount; i++) {
            LocalDate accrualStart = unadjustedDates.get(i);
            LocalDate accrualEnd = unadjustedDates.get(i + 1);
            LocalDate paymentDate = calendar.adjust(accrualEnd, bond.businessDayConvention());

            LocalDate refStart = accrualStart;
            LocalDate refEnd = accrualEnd;
            if (i == 0 && !forwardStub) {
                refEnd = accrualEnd;
                refStart = shiftMonths(accrualEnd, -monthsPerPeriod, preserveEom);
            } else if (i == periodCount - 1 && forwardStub) {
                refStart = accrualStart;
                refEnd = shiftMonths(accrualStart, monthsPerPeriod, preserveEom);
            }

            BigDecimal couponRate = effectiveCouponRate(bond.couponRate(), sortedSteps, accrualStart);
            BigDecimal yearFraction = bond.dayCount().yearFraction(
                    accrualStart,
                    accrualEnd,
                    refStart,
                    refEnd,
                    bond.frequency().periodsPerYear(),
                    preserveEom);

            BigDecimal couponAmount = remainingPrincipal
                    .multiply(couponRate, MathPrecision.MC)
                    .multiply(yearFraction, MathPrecision.MC);

            BigDecimal principalPaid = BigDecimal.ZERO;
            if (sortedAmort.isEmpty()) {
                if (i == periodCount - 1) {
                    principalPaid = remainingPrincipal;
                }
            } else {
                while (amortCursor < sortedAmort.size()) {
                    AmortizationStep step = sortedAmort.get(amortCursor);
                    if (!step.paymentDate().isAfter(accrualEnd) || i == periodCount - 1) {
                        principalPaid = principalPaid.add(
                                bond.faceValue().multiply(step.principalFraction(), MathPrecision.MC),
                                MathPrecision.MC);
                        amortCursor++;
                    } else {
                        break;
                    }
                }
                if (i == periodCount - 1) {
                    // Guarantee exact notional conservation on final date
                    principalPaid = remainingPrincipal;
                } else if (principalPaid.compareTo(remainingPrincipal) > 0) {
                    principalPaid = remainingPrincipal;
                }
            }

            BigDecimal totalAmount = couponAmount.add(principalPaid, MathPrecision.MC);
            flows.add(new CashFlow(
                    accrualStart,
                    accrualEnd,
                    paymentDate,
                    refStart,
                    refEnd,
                    couponRate,
                    remainingPrincipal,
                    couponAmount,
                    principalPaid,
                    totalAmount,
                    yearFraction
            ));

            remainingPrincipal = remainingPrincipal.subtract(principalPaid, MathPrecision.MC);
            if (remainingPrincipal.compareTo(BigDecimal.ZERO) < 0) {
                remainingPrincipal = BigDecimal.ZERO;
            }
        }
        return Collections.unmodifiableList(flows);
    }

    private static List<LocalDate> buildUnadjustedDates(BondTermSheet bond) {
        int months = bond.frequency().monthsPerPeriod();
        LocalDate issue = bond.issueDate();
        LocalDate maturity = bond.maturityDate();
        StubType stub = bond.stubType();

        List<LocalDate> dates = new ArrayList<>();
        if (stub == StubType.SHORT_BACK || stub == StubType.LONG_BACK) {
            boolean eom = bond.endOfMonth() && BusinessCalendar.isEndOfMonth(issue);
            dates.add(issue);
            int step = 1;
            while (true) {
                LocalDate next = shiftMonths(issue, step * months, eom);
                if (!next.isBefore(maturity)) {
                    break;
                }
                dates.add(next);
                step++;
            }
            if (stub == StubType.LONG_BACK && dates.size() > 1) {
                LocalDate lastRegular = dates.get(dates.size() - 1);
                LocalDate expectedFull = shiftMonths(lastRegular, months, eom);
                if (maturity.isBefore(expectedFull)) {
                    dates.remove(dates.size() - 1);
                }
            }
            dates.add(maturity);
        } else {
            boolean eom = bond.endOfMonth() && BusinessCalendar.isEndOfMonth(maturity);
            dates.add(maturity);
            int step = 1;
            while (true) {
                LocalDate prev = shiftMonths(maturity, -step * months, eom);
                if (!prev.isAfter(issue)) {
                    break;
                }
                dates.add(prev);
                step++;
            }
            if (stub == StubType.LONG_FRONT && dates.size() > 1) {
                LocalDate firstRegular = dates.get(dates.size() - 1);
                LocalDate expectedFull = shiftMonths(firstRegular, -months, eom);
                if (issue.isAfter(expectedFull)) {
                    dates.remove(dates.size() - 1);
                }
            }
            dates.add(issue);
            Collections.reverse(dates);
        }
        return dates;
    }

    private static LocalDate shiftMonths(LocalDate anchor, int months, boolean preserveEom) {
        LocalDate shifted = anchor.plusMonths(months);
        if (preserveEom && BusinessCalendar.isEndOfMonth(anchor)) {
            return shifted.withDayOfMonth(shifted.lengthOfMonth());
        }
        return shifted;
    }

    private static BigDecimal effectiveCouponRate(
            BigDecimal baseRate,
            List<CouponStep> sortedSteps,
            LocalDate periodStart) {
        BigDecimal effective = baseRate;
        for (CouponStep step : sortedSteps) {
            if (!step.effectiveDate().isAfter(periodStart)) {
                effective = step.couponRate();
            } else {
                break;
            }
        }
        return effective;
    }
}
