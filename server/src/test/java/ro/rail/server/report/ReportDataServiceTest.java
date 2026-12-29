package ro.rail.server.report;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.Test;

class ReportDataServiceTest {

    private static final LocalDate TODAY = LocalDate.of(2026, 12, 29);
    private static final LocalDate YESTERDAY = TODAY.minusDays(1);

    /** O sursă fixă: ieri și azi au circulații, ieri cu un conflict. */
    private static ReportSource twoDays() {
        return period -> new ReportInput(period.firstDay(TODAY), TODAY, List.of(
                new DayRecords(YESTERDAY,
                        List.of(ReportFixtures.run("T1", YESTERDAY, 0), ReportFixtures.run("T2", YESTERDAY, 30)),
                        List.of(ReportFixtures.conflict("T2", YESTERDAY))),
                new DayRecords(TODAY,
                        List.of(ReportFixtures.run("T1", TODAY, 4), ReportFixtures.run("T2", TODAY, 10)),
                        List.of())));
    }

    @Test
    void theWeekCoversAllDaysWithRunsAndSumsTheirFigures() {
        ReportData data = new ReportDataService(twoDays()).build(ReportPeriod.WEEK);

        assertEquals(ReportPeriod.WEEK, data.period());
        assertEquals(LocalDate.of(2026, 12, 23), data.from());
        assertEquals(TODAY, data.to());
        assertEquals(4, data.stats().trains());
        assertEquals(2, data.stats().punctualTrains());
        assertEquals(50.0, data.stats().punctualPercent(), 1e-9);
        assertEquals(11.0, data.stats().averageDelay(), 1e-9);
        assertEquals(30, data.stats().maxDelay());
        assertEquals(1, data.stats().conflicts());
        assertEquals(1, data.conflicts().size());
    }

    @Test
    void eachDayHasItsOwnFigures() {
        ReportData data = new ReportDataService(twoDays()).build(ReportPeriod.WEEK);

        assertEquals(2, data.days().size());
        DayStats yesterday = data.days().get(0);
        assertEquals(YESTERDAY, yesterday.date());
        assertEquals(50.0, yesterday.stats().punctualPercent(), 1e-9);
        assertEquals(15.0, yesterday.stats().averageDelay(), 1e-9);
        assertEquals(1, yesterday.stats().conflicts());
        DayStats today = data.days().get(1);
        assertEquals(TODAY, today.date());
        assertEquals(50.0, today.stats().punctualPercent(), 1e-9);
        assertEquals(0, today.stats().conflicts());
    }

    @Test
    void delayedTrainsAreListedWorstFirst() {
        ReportData data = new ReportDataService(twoDays()).build(ReportPeriod.WEEK);

        List<TrainDelay> delayed = data.delayedTrains();
        assertEquals(3, delayed.size()); // T1 de ieri, la timp, nu apare
        assertEquals(30, delayed.get(0).delay());
        assertEquals("T2", delayed.get(0).trainId());
        assertEquals(YESTERDAY, delayed.get(0).date());
        assertEquals("A", delayed.get(0).from());
        assertEquals("B", delayed.get(0).to());
        assertEquals(10, delayed.get(1).delay());
        assertEquals(4, delayed.get(2).delay());
    }

    @Test
    void theDayPeriodIsPassedToTheSource() {
        ReportSource source = period -> {
            assertEquals(ReportPeriod.DAY, period);
            return new ReportInput(TODAY, TODAY, List.of(
                    new DayRecords(TODAY, List.of(ReportFixtures.run("T1", TODAY, 0)), List.of())));
        };

        ReportData data = new ReportDataService(source).build(ReportPeriod.DAY);

        assertEquals(TODAY, data.from());
        assertEquals(TODAY, data.to());
        assertEquals(1, data.stats().trains());
        assertEquals(100.0, data.stats().punctualPercent(), 1e-9);
        assertTrue(data.delayedTrains().isEmpty());
    }

    @Test
    void aPeriodWithoutAnyRunGivesEmptyFigures() {
        ReportSource empty = period -> new ReportInput(period.firstDay(TODAY), TODAY, List.of());

        ReportData data = new ReportDataService(empty).build(ReportPeriod.WEEK);

        assertEquals(0, data.stats().trains());
        assertEquals(0.0, data.stats().punctualPercent(), 1e-9);
        assertTrue(data.days().isEmpty());
        assertTrue(data.delayedTrains().isEmpty());
        assertTrue(data.conflicts().isEmpty());
    }

    @Test
    void sourceErrorsAreNotHidden() {
        ReportSource broken = period -> {
            throw new IllegalStateException("Baza de date nu are o zi curentă");
        };

        assertThrows(IllegalStateException.class, () -> new ReportDataService(broken).build(ReportPeriod.DAY));
    }

    @Test
    void invertedWindowsAreRefused() {
        assertThrows(IllegalArgumentException.class, () -> new ReportInput(TODAY, YESTERDAY, List.of()));
    }

    @Test
    void theLastDayKeepsItsFullRunsForTheSchedule() {
        ReportData data = new ReportDataService(twoDays()).build(ReportPeriod.WEEK);

        assertEquals(List.of("T1", "T2"), data.lastDayRuns().stream().map(r -> r.train().id()).toList());
        assertTrue(data.lastDayRuns().stream().allMatch(r -> r.date().equals(TODAY)));
    }

    @Test
    void ifTheLastDayHasNoRunsTheScheduleIsEmpty() {
        ReportSource onlyYesterday = period -> new ReportInput(period.firstDay(TODAY), TODAY, List.of(
                new DayRecords(YESTERDAY, List.of(ReportFixtures.run("T1", YESTERDAY, 0)), List.of())));

        ReportData data = new ReportDataService(onlyYesterday).build(ReportPeriod.WEEK);

        assertTrue(data.lastDayRuns().isEmpty());
    }
}