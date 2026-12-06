package com.yubi.pricer.daycount;

import com.yubi.pricer.model.MathPrecision;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.Year;
import java.time.temporal.ChronoUnit;

/**
 * Institutional fixed-income day-count conventions implemented with DECIMAL128 precision.
 */
public enum DayCountConvention {

    ACT_360,
    ACT_365F,
    ACT_ACT_ISDA,
    ACT_ACT_ICMA,
    THIRTY_360_US,
    THIRTY_E_360;

    private static final BigDecimal BD_360 = BigDecimal.valueOf(360);
    private static final BigDecimal BD_365 = BigDecimal.valueOf(365);

    /**
     * Computes exact year fraction between {@code start} (inclusive) and {@code end} (exclusive).
     */
    public BigDecimal yearFraction(LocalDate start, LocalDate end) {
        return yearFraction(start, end, start, end, 1, false);
    }

    /**
     * Computes exact year fraction with coupon reference period and frequency context
     * required for ACT/ACT ICMA and EOM-aware stub calculations.
     */
    public BigDecimal yearFraction(
            LocalDate start,
            LocalDate end,
            LocalDate refStart,
            LocalDate refEnd,
            int frequency,
            boolean endOfMonth) {
        if (start == null || end == null) {
            throw new IllegalArgumentException("Start and end dates must not be null");
        }
        if (!end.isAfter(start)) {
            if (end.equals(start)) {
                return BigDecimal.ZERO;
            }
            throw new IllegalArgumentException("End date " + end + " must be on or after start date " + start);
        }

        return switch (this) {
            case ACT_360 -> BigDecimal.valueOf(ChronoUnit.DAYS.between(start, end))
                    .divide(BD_360, MathPrecision.MC);
            case ACT_365F -> BigDecimal.valueOf(ChronoUnit.DAYS.between(start, end))
                    .divide(BD_365, MathPrecision.MC);
            case ACT_ACT_ISDA -> actActIsda(start, end);
            case ACT_ACT_ICMA -> actActIcma(start, end, refStart, refEnd, Math.max(1, frequency), endOfMonth);
            case THIRTY_360_US -> thirty360Us(start, end);
            case THIRTY_E_360 -> thirtyE360(start, end);
        };
    }

    private static BigDecimal actActIsda(LocalDate start, LocalDate end) {
        int startYear = start.getYear();
        int endYear = end.getYear();
        if (startYear == endYear) {
            BigDecimal days = BigDecimal.valueOf(ChronoUnit.DAYS.between(start, end));
            BigDecimal denom = BigDecimal.valueOf(Year.isLeap(startYear) ? 366 : 365);
            return days.divide(denom, MathPrecision.MC);
        }

        BigDecimal total = BigDecimal.ZERO;
        LocalDate cursor = start;
        for (int year = startYear; year <= endYear; year++) {
            LocalDate boundary = (year == endYear) ? end : LocalDate.of(year + 1, 1, 1);
            long daysInSlice = ChronoUnit.DAYS.between(cursor, boundary);
            BigDecimal denom = BigDecimal.valueOf(Year.isLeap(year) ? 366 : 365);
            total = total.add(BigDecimal.valueOf(daysInSlice).divide(denom, MathPrecision.MC), MathPrecision.MC);
            cursor = boundary;
        }
        return total;
    }

    /**
     * Implements ACT/ACT ICMA with quasi-coupon sub-period splitting so long stubs
     * spanning > 1 regular coupon period never under/over-count relative to reference periods.
     */
    private static BigDecimal actActIcma(
            LocalDate start,
            LocalDate end,
            LocalDate refStart,
            LocalDate refEnd,
            int frequency,
            boolean endOfMonth) {
        BigDecimal freq = BigDecimal.valueOf(frequency);
        if (refStart != null && refEnd != null && refEnd.isAfter(refStart)
                && !start.isBefore(refStart) && !end.isAfter(refEnd)) {
            BigDecimal num = BigDecimal.valueOf(ChronoUnit.DAYS.between(start, end));
            BigDecimal den = freq.multiply(BigDecimal.valueOf(ChronoUnit.DAYS.between(refStart, refEnd)), MathPrecision.MC);
            return num.divide(den, MathPrecision.MC);
        }

        int monthsPerPeriod = Math.max(1, 12 / frequency);
        BigDecimal total = BigDecimal.ZERO;
        // Partition backward from end if anchored at refEnd or forward from start otherwise
        boolean walkBackward = (refEnd != null && end.equals(refEnd));
        if (walkBackward) {
            LocalDate cursor = end;
            while (cursor.isAfter(start)) {
                LocalDate prevQuasi = shiftMonths(cursor, -monthsPerPeriod, endOfMonth);
                LocalDate sliceStart = prevQuasi.isAfter(start) ? prevQuasi : start;
                BigDecimal sliceDays = BigDecimal.valueOf(ChronoUnit.DAYS.between(sliceStart, cursor));
                BigDecimal quasiDays = BigDecimal.valueOf(ChronoUnit.DAYS.between(prevQuasi, cursor));
                total = total.add(sliceDays.divide(freq.multiply(quasiDays, MathPrecision.MC), MathPrecision.MC), MathPrecision.MC);
                cursor = prevQuasi;
            }
        } else {
            LocalDate cursor = start;
            while (cursor.isBefore(end)) {
                LocalDate nextQuasi = shiftMonths(cursor, monthsPerPeriod, endOfMonth);
                LocalDate sliceEnd = nextQuasi.isBefore(end) ? nextQuasi : end;
                BigDecimal sliceDays = BigDecimal.valueOf(ChronoUnit.DAYS.between(cursor, sliceEnd));
                BigDecimal quasiDays = BigDecimal.valueOf(ChronoUnit.DAYS.between(cursor, nextQuasi));
                total = total.add(sliceDays.divide(freq.multiply(quasiDays, MathPrecision.MC), MathPrecision.MC), MathPrecision.MC);
                cursor = nextQuasi;
            }
        }
        return total;
    }

    private static BigDecimal thirty360Us(LocalDate start, LocalDate end) {
        int y1 = start.getYear();
        int m1 = start.getMonthValue();
        int d1 = start.getDayOfMonth();
        int y2 = end.getYear();
        int m2 = end.getMonthValue();
        int d2 = end.getDayOfMonth();

        boolean d1LastFeb = (m1 == 2 && d1 == start.lengthOfMonth());
        boolean d2LastFeb = (m2 == 2 && d2 == end.lengthOfMonth());
        if (d1LastFeb && d2LastFeb) {
            d2 = 30;
        }
        if (d1LastFeb || d1 == 31) {
            d1 = 30;
        }
        if (d2 == 31 && d1 >= 30) {
            d2 = 30;
        }

        long days = 360L * (y2 - y1) + 30L * (m2 - m1) + (d2 - d1);
        return BigDecimal.valueOf(days).divide(BD_360, MathPrecision.MC);
    }

    private static BigDecimal thirtyE360(LocalDate start, LocalDate end) {
        int d1 = Math.min(start.getDayOfMonth(), 30);
        int d2 = Math.min(end.getDayOfMonth(), 30);
        long days = 360L * (end.getYear() - start.getYear())
                + 30L * (end.getMonthValue() - start.getMonthValue())
                + (d2 - d1);
        return BigDecimal.valueOf(days).divide(BD_360, MathPrecision.MC);
    }

    private static LocalDate shiftMonths(LocalDate date, int months, boolean endOfMonth) {
        LocalDate shifted = date.plusMonths(months);
        if (endOfMonth && date.getDayOfMonth() == date.lengthOfMonth()) {
            return shifted.withDayOfMonth(shifted.lengthOfMonth());
        }
        return shifted;
    }
}
