package com.yubi.pricer.calendar;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.util.Collections;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * Immutable holiday and weekend calendar supporting standard financial centers
 * and deterministic business-day adjustment rules.
 */
public final class BusinessCalendar {

    private static final Map<String, BusinessCalendar> BUILT_IN = Map.of(
            "NONE", new BusinessCalendar("NONE", false, Set.of()),
            "WEEKEND_ONLY", new BusinessCalendar("WEEKEND_ONLY", true, Set.of()),
            "IN_MUMBAI", new BusinessCalendar("IN_MUMBAI", true, Set.of(
                    LocalDate.of(2024, 1, 26), LocalDate.of(2024, 8, 15), LocalDate.of(2024, 10, 2),
                    LocalDate.of(2025, 1, 26), LocalDate.of(2025, 8, 15), LocalDate.of(2025, 10, 2),
                    LocalDate.of(2026, 1, 26), LocalDate.of(2026, 8, 15), LocalDate.of(2026, 10, 2)
            )),
            "US_NY", new BusinessCalendar("US_NY", true, Set.of(
                    LocalDate.of(2024, 1, 1), LocalDate.of(2024, 7, 4), LocalDate.of(2024, 12, 25),
                    LocalDate.of(2025, 1, 1), LocalDate.of(2025, 7, 4), LocalDate.of(2025, 12, 25),
                    LocalDate.of(2026, 1, 1), LocalDate.of(2026, 7, 4), LocalDate.of(2026, 12, 25)
            )),
            "TARGET", new BusinessCalendar("TARGET", true, Set.of(
                    LocalDate.of(2024, 1, 1), LocalDate.of(2024, 5, 1), LocalDate.of(2024, 12, 25), LocalDate.of(2024, 12, 26),
                    LocalDate.of(2025, 1, 1), LocalDate.of(2025, 5, 1), LocalDate.of(2025, 12, 25), LocalDate.of(2025, 12, 26),
                    LocalDate.of(2026, 1, 1), LocalDate.of(2026, 5, 1), LocalDate.of(2026, 12, 25), LocalDate.of(2026, 12, 26)
            ))
    );

    private final String id;
    private final boolean excludeWeekends;
    private final Set<LocalDate> holidays;

    public BusinessCalendar(String id, boolean excludeWeekends, Set<LocalDate> holidays) {
        this.id = id;
        this.excludeWeekends = excludeWeekends;
        this.holidays = holidays == null ? Set.of() : Collections.unmodifiableSet(new HashSet<>(holidays));
    }

    public static BusinessCalendar of(String calendarId) {
        if (calendarId == null || calendarId.isBlank()) {
            return BUILT_IN.get("WEEKEND_ONLY");
        }
        return BUILT_IN.getOrDefault(calendarId.toUpperCase(), BUILT_IN.get("WEEKEND_ONLY"));
    }

    public String id() {
        return id;
    }

    public boolean isBusinessDay(LocalDate date) {
        if (excludeWeekends) {
            DayOfWeek dow = date.getDayOfWeek();
            if (dow == DayOfWeek.SATURDAY || dow == DayOfWeek.SUNDAY) {
                return false;
            }
        }
        return !holidays.contains(date);
    }

    public LocalDate adjust(LocalDate date, BusinessDayConvention convention) {
        if (convention == null || convention == BusinessDayConvention.UNADJUSTED || isBusinessDay(date)) {
            return date;
        }
        return switch (convention) {
            case UNADJUSTED -> date;
            case FOLLOWING -> shiftUntilBusinessDay(date, 1);
            case PRECEDING -> shiftUntilBusinessDay(date, -1);
            case MODIFIED_FOLLOWING -> {
                LocalDate shifted = shiftUntilBusinessDay(date, 1);
                yield shifted.getMonthValue() == date.getMonthValue()
                        ? shifted
                        : shiftUntilBusinessDay(date, -1);
            }
            case MODIFIED_PRECEDING -> {
                LocalDate shifted = shiftUntilBusinessDay(date, -1);
                yield shifted.getMonthValue() == date.getMonthValue()
                        ? shifted
                        : shiftUntilBusinessDay(date, 1);
            }
        };
    }

    public LocalDate addBusinessDays(LocalDate date, int businessDays) {
        if (businessDays == 0) {
            return date;
        }
        int step = businessDays > 0 ? 1 : -1;
        int remaining = Math.abs(businessDays);
        LocalDate cursor = date;
        while (remaining > 0) {
            cursor = cursor.plusDays(step);
            if (isBusinessDay(cursor)) {
                remaining--;
            }
        }
        return cursor;
    }

    public static boolean isEndOfMonth(LocalDate date) {
        return date.getDayOfMonth() == date.lengthOfMonth();
    }

    private LocalDate shiftUntilBusinessDay(LocalDate date, int stepDays) {
        LocalDate cursor = date;
        while (!isBusinessDay(cursor)) {
            cursor = cursor.plusDays(stepDays);
        }
        return cursor;
    }
}
