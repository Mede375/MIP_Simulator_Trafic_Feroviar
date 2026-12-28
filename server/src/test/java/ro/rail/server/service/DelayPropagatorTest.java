package ro.rail.server.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.Test;
import ro.rail.common.model.DayOverflowException;
import ro.rail.common.model.DayTime;
import ro.rail.common.model.RouteStop;
import ro.rail.common.model.RunStop;
import ro.rail.common.model.Train;
import ro.rail.common.model.TrainRun;

class DelayPropagatorTest {

    private static final LocalDate DAY = LocalDate.of(2026, 12, 28);

    private final DelayPropagator propagator = new DelayPropagator();

    /** BRV 08:00 → PLO 09:00/09:05 → SIN 10:00/10:02 → BUC 11:00. */
    private static Train train() {
        return trainEndingAt(DayTime.of(11, 0));
    }

    private static Train trainEndingAt(DayTime lastArrival) {
        return new Train("IR1621", null, List.of(
                new RouteStop(1, "BRV", null, DayTime.of(8, 0)),
                new RouteStop(2, "PLO", DayTime.of(9, 0), DayTime.of(9, 5)),
                new RouteStop(3, "SIN", DayTime.of(10, 0), DayTime.of(10, 2)),
                new RouteStop(4, "BUC", lastArrival, null)));
    }

    private static TrainRun onTime() {
        return TrainRun.scheduled(train(), DAY);
    }

    @Test
    void delayAtAStopShiftsThatStopAndAllTheNextOnes() {
        TrainRun result = propagator.propagate(onTime(), 2, 10);

        RunStop plo = result.stopAt(2);
        assertEquals(DayTime.of(9, 10), plo.actualArrival());
        assertEquals(DayTime.of(9, 15), plo.actualDeparture());
        RunStop sin = result.stopAt(3);
        assertEquals(DayTime.of(10, 10), sin.actualArrival());
        assertEquals(DayTime.of(10, 12), sin.actualDeparture());
        RunStop buc = result.stopAt(4);
        assertEquals(DayTime.of(11, 10), buc.actualArrival());
        assertNull(buc.actualDeparture());
    }

    @Test
    void stopsBeforeTheDelayStayUntouched() {
        TrainRun before = onTime();

        TrainRun result = propagator.propagate(before, 3, 7);

        assertEquals(before.stopAt(1), result.stopAt(1));
        assertEquals(before.stopAt(2), result.stopAt(2));
        assertEquals(0, result.stopAt(2).delayMinutes());
        assertEquals(7, result.stopAt(3).delayMinutes());
    }

    @Test
    void plannedIntervalsArePreserved() {
        TrainRun result = propagator.propagate(onTime(), 2, 25);

        for (int seq = 2; seq <= 4; seq++) {
            RunStop planned = onTime().stopAt(seq);
            RunStop actual = result.stopAt(seq);
            if (planned.plannedArrival() != null && planned.plannedDeparture() != null) {
                assertEquals(
                        planned.plannedDeparture().getMinutes() - planned.plannedArrival().getMinutes(),
                        actual.actualDeparture().getMinutes() - actual.actualArrival().getMinutes(),
                        "staționarea din gara " + seq);
            }
        }
        int plannedLeg = onTime().stopAt(3).plannedArrival().getMinutes()
                - onTime().stopAt(2).plannedDeparture().getMinutes();
        int actualLeg = result.stopAt(3).actualArrival().getMinutes()
                - result.stopAt(2).actualDeparture().getMinutes();
        assertEquals(plannedLeg, actualLeg);
    }

    @Test
    void plannedTimesAreNeverChanged() {
        TrainRun result = propagator.propagate(onTime(), 1, 30);

        for (int seq = 1; seq <= 4; seq++) {
            assertEquals(onTime().stopAt(seq).plannedArrival(), result.stopAt(seq).plannedArrival());
            assertEquals(onTime().stopAt(seq).plannedDeparture(), result.stopAt(seq).plannedDeparture());
        }
    }

    @Test
    void delayAtTheFirstStopShiftsTheWholeTrain() {
        TrainRun result = propagator.propagate(onTime(), 1, 5);

        assertEquals(DayTime.of(8, 5), result.stopAt(1).actualDeparture());
        assertNull(result.stopAt(1).actualArrival());
        assertTrue(result.stops().stream().allMatch(s -> s.delayMinutes() == 5));
    }

    @Test
    void delayAtTheLastStopShiftsOnlyTheArrival() {
        TrainRun result = propagator.propagate(onTime(), 4, 12);

        assertEquals(DayTime.of(11, 12), result.stopAt(4).actualArrival());
        assertEquals(onTime().stopAt(3), result.stopAt(3));
    }

    @Test
    void delaysAccumulate() {
        TrainRun once = propagator.propagate(onTime(), 2, 10);

        TrainRun twice = propagator.propagate(once, 3, 5);

        assertEquals(10, twice.stopAt(2).delayMinutes());
        assertEquals(15, twice.stopAt(3).delayMinutes());
        assertEquals(15, twice.stopAt(4).delayMinutes());
        assertEquals(DayTime.of(11, 15), twice.stopAt(4).actualArrival());
    }

    @Test
    void anEarlierActualDwellIsKeptWhenAnotherDelayArrives() {
        // în PLO staționarea efectivă a fost mărită la 20 min (de exemplu din cauza unui conflict)
        RunStop plo = onTime().stopAt(2);
        RunStop longer = new RunStop(2, "PLO", plo.plannedArrival(), plo.plannedDeparture(),
                DayTime.of(9, 0), DayTime.of(9, 20));
        List<RunStop> stops = List.of(onTime().stopAt(1), longer, onTime().stopAt(3), onTime().stopAt(4));
        TrainRun run = new TrainRun(train(), DAY, stops);

        TrainRun result = propagator.propagate(run, 2, 10);

        assertEquals(DayTime.of(9, 10), result.stopAt(2).actualArrival());
        assertEquals(DayTime.of(9, 30), result.stopAt(2).actualDeparture());
    }

    @Test
    void theOriginalRunIsNeverModified() {
        TrainRun original = onTime();

        propagator.propagate(original, 2, 40);

        assertEquals(onTime(), original);
    }

    @Test
    void resultStillMatchesTheRouteOfTheTrain() {
        TrainRun result = propagator.propagate(onTime(), 2, 3);

        assertEquals(train(), result.train());
        assertEquals(DAY, result.date());
        assertEquals(4, result.stops().size());
    }

    @Test
    void anArrivalPast2359IsDayOverflow() {
        TrainRun run = TrainRun.scheduled(trainEndingAt(DayTime.of(23, 30)), DAY);

        assertThrows(DayOverflowException.class, () -> propagator.propagate(run, 2, 30));
    }

    @Test
    void aDeparturePast2359IsDayOverflow() {
        Train t = new Train("R1", null, List.of(
                new RouteStop(1, "A", null, DayTime.of(23, 50)),
                new RouteStop(2, "B", DayTime.of(23, 55), null)));
        TrainRun run = TrainRun.scheduled(t, DAY);

        assertThrows(DayOverflowException.class, () -> propagator.propagate(run, 1, 10));
    }

    @Test
    void exactly2359IsStillAllowed() {
        TrainRun run = TrainRun.scheduled(trainEndingAt(DayTime.of(23, 0)), DAY);

        TrainRun result = propagator.propagate(run, 4, 59);

        assertEquals(DayTime.of(23, 59), result.stopAt(4).actualArrival());
        assertThrows(DayOverflowException.class, () -> propagator.propagate(run, 4, 60));
    }

    @Test
    void overflowAtTheEndStopsTheWholePropagationEvenIfEarlierStopsFit() {
        TrainRun run = TrainRun.scheduled(trainEndingAt(DayTime.of(23, 30)), DAY);

        assertThrows(DayOverflowException.class, () -> propagator.propagate(run, 1, 31));
        assertEquals(TrainRun.scheduled(trainEndingAt(DayTime.of(23, 30)), DAY), run);
    }

    @Test
    void minutesMustBePositive() {
        assertThrows(IllegalArgumentException.class, () -> propagator.propagate(onTime(), 2, 0));
        assertThrows(IllegalArgumentException.class, () -> propagator.propagate(onTime(), 2, -5));
    }

    @Test
    void seqMustExistInTheRun() {
        assertThrows(IllegalArgumentException.class, () -> propagator.propagate(onTime(), 0, 5));
        assertThrows(IllegalArgumentException.class, () -> propagator.propagate(onTime(), 5, 5));
        assertThrows(IllegalArgumentException.class, () -> propagator.propagate(onTime(), -1, 5));
    }

    @Test
    void nullRunIsRejected() {
        assertThrows(NullPointerException.class, () -> propagator.propagate(null, 1, 5));
    }
}