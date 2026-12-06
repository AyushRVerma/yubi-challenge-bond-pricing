package com.yubi.pricer.engine;

import com.yubi.pricer.calendar.BusinessCalendar;
import com.yubi.pricer.curve.YieldCurve;
import com.yubi.pricer.daycount.DayCountConvention;
import com.yubi.pricer.model.BondTermSheet;
import com.yubi.pricer.model.CallScheduleEntry;
import com.yubi.pricer.model.CashFlow;
import com.yubi.pricer.model.Frequency;
import com.yubi.pricer.model.MathPrecision;
import com.yubi.pricer.schedule.ScheduleGenerator;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;

/**
 * Authoritative deterministic bond pricing engine with dual-path execution:
 * 1) Exact DECIMAL128 BigDecimal valuation + Street-Convention YTM + Yield-to-Worst + DV01/Convexity
 * 2) Zero-BigDecimal-loop primitive fast path for high-throughput batch evaluation
 */
public final class BondPricingEngine {

    private static final BigDecimal BD_365_25 = new BigDecimal("365.25");

    public PricingResult price(BondTermSheet bond, LocalDate tradeDate, YieldCurve curve) {
        List<CashFlow> schedule = ScheduleGenerator.generate(bond);
        return priceWithSchedule(bond, schedule, tradeDate, curve);
    }

    public PricingResult priceWithSchedule(
            BondTermSheet bond,
            List<CashFlow> schedule,
            LocalDate tradeDate,
            YieldCurve curve) {
        if (tradeDate == null || curve == null) {
            throw new IllegalArgumentException("tradeDate and curve must not be null");
        }
        BusinessCalendar calendar = BusinessCalendar.of(bond.calendarId());
        LocalDate settlementDate = calendar.addBusinessDays(tradeDate, bond.settlementLagDays());

        if (!settlementDate.isBefore(bond.maturityDate())) {
            return new PricingResult(
                    bond.bondId(), settlementDate,
                    BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO,
                    BigDecimal.ZERO, BigDecimal.ZERO,
                    BigDecimal.ZERO, BigDecimal.ZERO, bond.zSpread(),
                    BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO,
                    0, false);
        }

        int effectiveFreq = bond.frequency() == Frequency.ZERO ? 1 : bond.frequency().periodsPerYear();
        int activeIdx = findActivePeriodIndex(schedule, settlementDate);
        CashFlow activeFlow = schedule.get(activeIdx);

        boolean exDividend = bond.exDividendDays() > 0
                && !settlementDate.isBefore(activeFlow.accrualStart())
                && ChronoUnit.DAYS.between(settlementDate, activeFlow.paymentDate()) <= bond.exDividendDays();

        BigDecimal accruedInterest = computeAccruedInterest(bond, activeFlow, settlementDate, effectiveFreq, exDividend);
        BigDecimal fractionalPeriod = computeFractionalPeriod(bond, activeFlow, settlementDate, effectiveFreq);

        List<YtmSolver.StreetFlow> streetFlows = new ArrayList<>();
        BigDecimal dirtyPrice = BigDecimal.ZERO;

        for (int i = activeIdx; i < schedule.size(); i++) {
            CashFlow cf = schedule.get(i);
            if (!cf.paymentDate().isAfter(settlementDate)) {
                continue;
            }
            BigDecimal cash = (i == activeIdx && exDividend) ? cf.principalAmount() : cf.totalAmount();
            if (cash.compareTo(BigDecimal.ZERO) == 0) {
                continue;
            }
            BigDecimal tYears = BigDecimal.valueOf(ChronoUnit.DAYS.between(settlementDate, cf.paymentDate()))
                    .divide(BD_365_25, MathPrecision.MC);
            BigDecimal expPeriods = fractionalPeriod.add(BigDecimal.valueOf(i - activeIdx), MathPrecision.MC);

            BigDecimal df = curve.discountFactorWithZSpread(tYears, bond.zSpread());
            dirtyPrice = dirtyPrice.add(cash.multiply(df, MathPrecision.MC), MathPrecision.MC);
            streetFlows.add(new YtmSolver.StreetFlow(cash, expPeriods, tYears));
        }

        BigDecimal cleanPrice = dirtyPrice.subtract(accruedInterest, MathPrecision.MC);
        BigDecimal scale100 = MathPrecision.HUNDRED.divide(bond.faceValue(), MathPrecision.MC);
        BigDecimal dirtyPct = dirtyPrice.multiply(scale100, MathPrecision.MC);
        BigDecimal cleanPct = cleanPrice.multiply(scale100, MathPrecision.MC);

        BigDecimal ytm = YtmSolver.solveYtm(streetFlows, dirtyPrice, effectiveFreq, bond.couponRate());
        BigDecimal ytw = computeYieldToWorst(bond, schedule, settlementDate, activeIdx, exDividend,
                fractionalPeriod, dirtyPrice, effectiveFreq, ytm);

        RiskNumbers risk = computeRiskMetrics(streetFlows, dirtyPrice, ytm, effectiveFreq);

        return new PricingResult(
                bond.bondId(),
                settlementDate,
                dirtyPrice,
                cleanPrice,
                accruedInterest,
                dirtyPct,
                cleanPct,
                ytm,
                ytw,
                bond.zSpread(),
                risk.macaulayDuration(),
                risk.modifiedDuration(),
                risk.dv01(),
                risk.convexity(),
                streetFlows.size(),
                exDividend
        );
    }

    /**
     * Zero-BigDecimal-loop fast path for high-throughput batch evaluation, verified against exact BigDecimal path.
     */
    public FastPricingResult priceFast(
            BondTermSheet bond,
            List<CashFlow> schedule,
            LocalDate tradeDate,
            YieldCurve curve) {
        BusinessCalendar calendar = BusinessCalendar.of(bond.calendarId());
        LocalDate settlementDate = calendar.addBusinessDays(tradeDate, bond.settlementLagDays());
        if (!settlementDate.isBefore(bond.maturityDate())) {
            return new FastPricingResult(bond.bondId(), 0, 0, 0, 0, 0, 0, 0);
        }

        int effectiveFreq = bond.frequency() == Frequency.ZERO ? 1 : bond.frequency().periodsPerYear();
        int activeIdx = findActivePeriodIndex(schedule, settlementDate);
        CashFlow activeFlow = schedule.get(activeIdx);
        boolean exDividend = bond.exDividendDays() > 0
                && !settlementDate.isBefore(activeFlow.accrualStart())
                && ChronoUnit.DAYS.between(settlementDate, activeFlow.paymentDate()) <= bond.exDividendDays();

        double ai = computeAccruedInterest(bond, activeFlow, settlementDate, effectiveFreq, exDividend).doubleValue();
        double w = computeFractionalPeriod(bond, activeFlow, settlementDate, effectiveFreq).doubleValue();
        double z = bond.zSpread().doubleValue();

        int maxFlows = schedule.size() - activeIdx;
        double[] amounts = new double[maxFlows];
        double[] exponents = new double[maxFlows];
        int count = 0;
        double dirty = 0.0;

        for (int i = activeIdx; i < schedule.size(); i++) {
            CashFlow cf = schedule.get(i);
            if (!cf.paymentDate().isAfter(settlementDate)) {
                continue;
            }
            double cash = (i == activeIdx && exDividend)
                    ? cf.principalAmount().doubleValue()
                    : cf.totalAmount().doubleValue();
            if (cash == 0.0) {
                continue;
            }
            double tYears = ChronoUnit.DAYS.between(settlementDate, cf.paymentDate()) / 365.25;
            double df = curve.discountFactorFast(tYears, z);
            dirty += cash * df;
            amounts[count] = cash;
            exponents[count] = w + (i - activeIdx);
            count++;
        }

        if (count < maxFlows) {
            amounts = java.util.Arrays.copyOf(amounts, count);
            exponents = java.util.Arrays.copyOf(exponents, count);
        }

        double ytm = YtmSolver.solveYtmFast(amounts, exponents, dirty, effectiveFreq);
        double base = 1.0 + ytm / effectiveFreq;
        double weightedT = 0.0;
        double d2Sum = 0.0;
        for (int i = 0; i < count; i++) {
            double k = exponents[i];
            double pv = amounts[i] * Math.pow(base, -k);
            weightedT += (k / effectiveFreq) * pv;
            d2Sum += k * (k + 1.0) * amounts[i] * Math.pow(base, -(k + 2.0));
        }
        double macDur = dirty > 0 ? weightedT / dirty : 0.0;
        double modDur = macDur / base;
        double convexity = dirty > 0 ? d2Sum / (effectiveFreq * effectiveFreq * dirty) : 0.0;
        double dv01 = dirty * modDur * 0.0001;

        return new FastPricingResult(bond.bondId(), dirty, dirty - ai, ai, ytm, modDur, dv01, convexity);
    }

    private static int findActivePeriodIndex(List<CashFlow> schedule, LocalDate settlementDate) {
        for (int i = 0; i < schedule.size(); i++) {
            CashFlow cf = schedule.get(i);
            if (cf.accrualEnd().isAfter(settlementDate) && cf.paymentDate().isAfter(settlementDate)) {
                return i;
            }
        }
        return schedule.size() - 1;
    }

    private static BigDecimal computeAccruedInterest(
            BondTermSheet bond,
            CashFlow activeFlow,
            LocalDate settlementDate,
            int effectiveFreq,
            boolean exDividend) {
        if (bond.frequency() == Frequency.ZERO || !settlementDate.isAfter(activeFlow.accrualStart())) {
            return BigDecimal.ZERO;
        }
        DayCountConvention dcc = bond.dayCount();
        if (exDividend) {
            BigDecimal remFrac = dcc.yearFraction(
                    settlementDate,
                    activeFlow.accrualEnd(),
                    activeFlow.refPeriodStart(),
                    activeFlow.refPeriodEnd(),
                    effectiveFreq,
                    bond.endOfMonth());
            return activeFlow.outstandingNotional()
                    .multiply(activeFlow.couponRate(), MathPrecision.MC)
                    .multiply(remFrac, MathPrecision.MC)
                    .negate();
        }
        BigDecimal accruedFrac = dcc.yearFraction(
                activeFlow.accrualStart(),
                settlementDate,
                activeFlow.refPeriodStart(),
                activeFlow.refPeriodEnd(),
                effectiveFreq,
                bond.endOfMonth());
        return activeFlow.outstandingNotional()
                .multiply(activeFlow.couponRate(), MathPrecision.MC)
                .multiply(accruedFrac, MathPrecision.MC);
    }

    private static BigDecimal computeFractionalPeriod(
            BondTermSheet bond,
            CashFlow activeFlow,
            LocalDate settlementDate,
            int effectiveFreq) {
        LocalDate start = settlementDate.isBefore(activeFlow.accrualStart())
                ? activeFlow.accrualStart()
                : settlementDate;
        if (bond.frequency() == Frequency.ZERO) {
            return bond.dayCount().yearFraction(
                    start, activeFlow.accrualEnd(), activeFlow.refPeriodStart(), activeFlow.refPeriodEnd(), 1, bond.endOfMonth());
        }
        BigDecimal rem = bond.dayCount().yearFraction(
                start, activeFlow.accrualEnd(), activeFlow.refPeriodStart(), activeFlow.refPeriodEnd(),
                effectiveFreq, bond.endOfMonth());
        BigDecimal full = activeFlow.yearFraction();
        if (full.compareTo(BigDecimal.ZERO) <= 0) {
            return BigDecimal.ONE;
        }
        return rem.divide(full, MathPrecision.MC);
    }

    private static BigDecimal computeYieldToWorst(
            BondTermSheet bond,
            List<CashFlow> schedule,
            LocalDate settlementDate,
            int activeIdx,
            boolean exDividend,
            BigDecimal fractionalPeriod,
            BigDecimal dirtyPrice,
            int effectiveFreq,
            BigDecimal ytm) {
        if (bond.callSchedule().isEmpty()) {
            return ytm;
        }
        BigDecimal worst = ytm;
        for (CallScheduleEntry call : bond.callSchedule()) {
            if (!call.callDate().isAfter(settlementDate) || call.callDate().isAfter(bond.maturityDate())) {
                continue;
            }
            List<YtmSolver.StreetFlow> callFlows = new ArrayList<>();
            BigDecimal outstandingAtCall = bond.faceValue();
            for (int i = activeIdx; i < schedule.size(); i++) {
                CashFlow cf = schedule.get(i);
                BigDecimal expPeriod = fractionalPeriod.add(BigDecimal.valueOf(i - activeIdx), MathPrecision.MC);
                if (cf.accrualEnd().isBefore(call.callDate())) {
                    BigDecimal cash = (i == activeIdx && exDividend) ? cf.principalAmount() : cf.totalAmount();
                    BigDecimal tYears = BigDecimal.valueOf(ChronoUnit.DAYS.between(settlementDate, cf.paymentDate()))
                            .divide(BD_365_25, MathPrecision.MC);
                    callFlows.add(new YtmSolver.StreetFlow(cash, expPeriod, tYears));
                    outstandingAtCall = cf.outstandingNotional().subtract(cf.principalAmount(), MathPrecision.MC);
                } else if (cf.accrualEnd().equals(call.callDate())) {
                    // Call exercise on coupon date: pay coupon + call redemption at exact coupon exponent
                    BigDecimal couponCash = (i == activeIdx && exDividend) ? BigDecimal.ZERO : cf.couponAmount();
                    BigDecimal callRedemption = cf.outstandingNotional()
                            .multiply(call.callPricePct(), MathPrecision.MC)
                            .divide(MathPrecision.HUNDRED, MathPrecision.MC);
                    BigDecimal tCall = BigDecimal.valueOf(ChronoUnit.DAYS.between(settlementDate, cf.paymentDate()))
                            .divide(BD_365_25, MathPrecision.MC);
                    callFlows.add(new YtmSolver.StreetFlow(
                            couponCash.add(callRedemption, MathPrecision.MC),
                            expPeriod,
                            tCall));
                    break;
                } else {
                    // Mid-period call exercise: accrue coupon from accrualStart to callDate + call redemption
                    BigDecimal stubFrac = bond.dayCount().yearFraction(
                            cf.accrualStart(),
                            call.callDate(),
                            cf.refPeriodStart(),
                            cf.refPeriodEnd(),
                            effectiveFreq,
                            bond.endOfMonth());
                    BigDecimal stubCoupon = (i == activeIdx && exDividend)
                            ? BigDecimal.ZERO
                            : cf.outstandingNotional()
                                    .multiply(cf.couponRate(), MathPrecision.MC)
                                    .multiply(stubFrac, MathPrecision.MC);
                    BigDecimal callRedemption = cf.outstandingNotional()
                            .multiply(call.callPricePct(), MathPrecision.MC)
                            .divide(MathPrecision.HUNDRED, MathPrecision.MC);
                    BigDecimal tCall = BigDecimal.valueOf(ChronoUnit.DAYS.between(settlementDate, call.callDate()))
                            .divide(BD_365_25, MathPrecision.MC);

                    BigDecimal expCall;
                    if (bond.frequency() == Frequency.ZERO) {
                        expCall = bond.dayCount().yearFraction(
                                settlementDate, call.callDate(), cf.refPeriodStart(), cf.refPeriodEnd(),
                                1, bond.endOfMonth());
                    } else if (i == activeIdx) {
                        BigDecimal settleToCall = bond.dayCount().yearFraction(
                                settlementDate, call.callDate(), cf.refPeriodStart(), cf.refPeriodEnd(),
                                effectiveFreq, bond.endOfMonth());
                        expCall = cf.yearFraction().compareTo(BigDecimal.ZERO) > 0
                                ? settleToCall.divide(cf.yearFraction(), MathPrecision.MC)
                                : fractionalPeriod;
                    } else {
                        BigDecimal ratio = cf.yearFraction().compareTo(BigDecimal.ZERO) > 0
                                ? stubFrac.divide(cf.yearFraction(), MathPrecision.MC)
                                : BigDecimal.ZERO;
                        expCall = fractionalPeriod
                                .add(BigDecimal.valueOf(i - activeIdx - 1L), MathPrecision.MC)
                                .add(ratio, MathPrecision.MC);
                    }
                    callFlows.add(new YtmSolver.StreetFlow(
                            stubCoupon.add(callRedemption, MathPrecision.MC),
                            expCall,
                            tCall));
                    break;
                }
            }
            if (!callFlows.isEmpty() && outstandingAtCall.compareTo(BigDecimal.ZERO) >= 0) {
                BigDecimal ytc = YtmSolver.solveYtm(callFlows, dirtyPrice, effectiveFreq, ytm);
                if (ytc.compareTo(worst) < 0) {
                    worst = ytc;
                }
            }
        }
        return worst;
    }

    private record RiskNumbers(
            BigDecimal macaulayDuration,
            BigDecimal modifiedDuration,
            BigDecimal dv01,
            BigDecimal convexity
    ) {
    }

    private static RiskNumbers computeRiskMetrics(
            List<YtmSolver.StreetFlow> flows,
            BigDecimal dirtyPrice,
            BigDecimal ytm,
            int frequency) {
        if (flows.isEmpty() || dirtyPrice.compareTo(BigDecimal.ZERO) <= 0) {
            return new RiskNumbers(BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO);
        }
        BigDecimal freq = BigDecimal.valueOf(frequency);
        BigDecimal base = MathPrecision.ONE.add(ytm.divide(freq, MathPrecision.MC), MathPrecision.MC);
        BigDecimal invBase = MathPrecision.ONE.divide(base, MathPrecision.MC);
        BigDecimal invBaseSq = invBase.multiply(invBase, MathPrecision.MC);

        BigDecimal w0 = flows.get(0).exponentYearsPeriods();
        BigDecimal df = MathPrecision.pow(invBase, w0);
        BigDecimal prevExp = w0;

        BigDecimal weightedT = BigDecimal.ZERO;
        BigDecimal d2Sum = BigDecimal.ZERO;
        for (YtmSolver.StreetFlow flow : flows) {
            BigDecimal k = flow.exponentYearsPeriods();
            BigDecimal delta = k.subtract(prevExp, MathPrecision.MC);
            if (delta.compareTo(BigDecimal.ZERO) != 0) {
                df = delta.compareTo(BigDecimal.ONE) == 0
                        ? df.multiply(invBase, MathPrecision.MC)
                        : df.multiply(MathPrecision.pow(invBase, delta), MathPrecision.MC);
                prevExp = k;
            }
            BigDecimal pv = flow.amount().multiply(df, MathPrecision.MC);
            BigDecimal tYears = k.divide(freq, MathPrecision.MC);
            weightedT = weightedT.add(tYears.multiply(pv, MathPrecision.MC), MathPrecision.MC);

            BigDecimal d2Factor = k.multiply(k.add(MathPrecision.ONE, MathPrecision.MC), MathPrecision.MC)
                    .multiply(pv, MathPrecision.MC)
                    .multiply(invBaseSq, MathPrecision.MC);
            d2Sum = d2Sum.add(d2Factor, MathPrecision.MC);
        }

        BigDecimal macDur = weightedT.divide(dirtyPrice, MathPrecision.MC);
        BigDecimal modDur = macDur.divide(base, MathPrecision.MC);
        BigDecimal convexity = d2Sum.divide(freq.multiply(freq, MathPrecision.MC).multiply(dirtyPrice, MathPrecision.MC), MathPrecision.MC);

        BigDecimal pUp = YtmSolver.priceFromYield(flows, ytm.add(MathPrecision.BASIS_POINT, MathPrecision.MC), frequency);
        BigDecimal pDown = YtmSolver.priceFromYield(flows, ytm.subtract(MathPrecision.BASIS_POINT, MathPrecision.MC), frequency);
        BigDecimal dv01 = pDown.subtract(pUp, MathPrecision.MC).divide(MathPrecision.TWO, MathPrecision.MC);

        return new RiskNumbers(macDur, modDur, dv01, convexity);
    }
}
