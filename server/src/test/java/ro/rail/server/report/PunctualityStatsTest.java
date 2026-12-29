package ro.rail.server.report;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.Test;
import ro.rail.common.model.TrainRun;

class PunctualityStatsTest {

    private static final LocalDate DAY = LocalDate.of(2026, 12, 29);

    @Test
    void percentAverageMaximumAndConflictsAreComputed() {
        List<TrainRun> runs = List.of(
                ReportFixtures.run("T1", DAY, 0),
                ReportFixtures.run("T2", DAY, 5),
                ReportFixtures.run("T3", DAY, 6),
                ReportFixtures.run("T4", DAY, 25));

        PunctualityStats stats = PunctualityStats.of(runs, 3);

        assertEquals(4, stats.trains());
        assertEquals(2, stats.punctualTrains());
        assertEquals(2, stats.lateTrains());
        assertEquals(50.0, stats.punctualPercent(), 1e-9);
        assertEquals(9.0, stats.averageDelay(), 1e-9);
        assertEquals(25, stats.maxDelay());
        assertEquals(3, stats.conflicts());
    }

    @Test
    void fiveMinutesIsStillPunctualAndSixIsNot() {
        assertEquals(100.0, PunctualityStats.of(List.of(ReportFixtures.run("T1", DAY, 5)), 0).punctualPercent(), 1e-9);
        assertEquals(0.0, PunctualityStats.of(List.of(ReportFixtures.run("T1", DAY, 6)), 0).punctualPercent(), 1e-9);
    }

    @Test
    void theDelayIsMeasuredAtTheDestination() {
        TrainRun run = ReportFixtures.run("T1", DAY, 12);

        assertEquals(12, PunctualityStats.destinationDelay(run));
    }

    @Test
    void noRunsMeansZeroEverywhereInsteadOfADivisionByZero() {
        PunctualityStats stats = PunctualityStats.of(List.of(), 0);

        assertEquals(0, stats.trains());
        assertEquals(0.0, stats.punctualPercent(), 1e-9);
        assertEquals(0.0, stats.averageDelay(), 1e-9);
        assertEquals(0, stats.maxDelay());
    }

    @Test
    void allTrainsOnTimeGiveOneHundredPercent() {
        PunctualityStats stats = PunctualityStats.of(
                List.of(ReportFixtures.run("T1", DAY, 0), ReportFixtures.run("T2", DAY, 0)), 0);

        assertEquals(100.0, stats.punctualPercent(), 1e-9);
        assertEquals(0.0, stats.averageDelay(), 1e-9);
        assertEquals(0, stats.lateTrains());
    }

    @Test
    void inconsistentCountsAreRefused() {
        assertThrows(IllegalArgumentException.class, () -> new PunctualityStats(2, 3, 0, 0, 0));
        assertThrows(IllegalArgumentException.class, () -> new PunctualityStats(-1, 0, 0, 0, 0));
        assertThrows(IllegalArgumentException.class, () -> new PunctualityStats(1, 1, 0, 0, -1));
    }
}