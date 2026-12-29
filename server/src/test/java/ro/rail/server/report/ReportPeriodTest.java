package ro.rail.server.report;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.time.LocalDate;
import org.junit.jupiter.api.Test;

class ReportPeriodTest {

    private static final LocalDate TODAY = LocalDate.of(2026, 12, 29);

    @Test
    void theDayIsJustToday() {
        assertEquals(1, ReportPeriod.DAY.days());
        assertEquals(TODAY, ReportPeriod.DAY.firstDay(TODAY));
    }

    @Test
    void theWeekIsTheLastSevenDaysEndingToday() {
        assertEquals(7, ReportPeriod.WEEK.days());
        assertEquals(LocalDate.of(2026, 12, 23), ReportPeriod.WEEK.firstDay(TODAY));
    }

    @Test
    void theWeekCrossesTheYearBoundary() {
        assertEquals(LocalDate.of(2026, 12, 29), ReportPeriod.WEEK.firstDay(LocalDate.of(2027, 1, 4)));
    }

    @Test
    void parseIgnoresCaseAndSpaces() {
        assertEquals(ReportPeriod.WEEK, ReportPeriod.parse(" week "));
        assertEquals(ReportPeriod.DAY, ReportPeriod.parse("DAY"));
    }

    @Test
    void parseRefusesMissingOrUnknownPeriods() {
        assertThrows(IllegalArgumentException.class, () -> ReportPeriod.parse(null));
        assertThrows(IllegalArgumentException.class, () -> ReportPeriod.parse("  "));
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class, () -> ReportPeriod.parse("month"));
        assertEquals("Perioadă necunoscută: \"month\" (se acceptă DAY sau WEEK)", e.getMessage());
    }
}