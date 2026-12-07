package ro.rail.common.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static ro.rail.common.model.TestFixtures.t;

import org.junit.jupiter.api.Test;

class RunStopTest {

    @Test
    void scheduledCopiesPlannedTimesAndHasNoDelay() {
        RouteStop rs = new RouteStop(2, "B", t(8, 30), t(8, 35));
        RunStop run = RunStop.scheduled(rs);
        assertEquals(t(8, 30), run.actualArrival());
        assertEquals(t(8, 35), run.actualDeparture());
        assertEquals(0, run.delayMinutes());
    }

    @Test
    void matchesRouteStopBySeqAndStation() {
        RouteStop rs = new RouteStop(2, "B", t(8, 30), t(8, 35));
        RunStop run = RunStop.scheduled(rs);
        assertTrue(run.matches(rs));
        assertFalse(run.matches(new RouteStop(3, "B", t(8, 30), t(8, 35))));
        assertFalse(run.matches(new RouteStop(2, "X", t(8, 30), t(8, 35))));
    }

    @Test
    void matchesComparesStationIdsByContent() {
        RunStop run = RunStop.scheduled(new RouteStop(2, "B", t(8, 30), t(8, 35)));
        RouteStop sameContent = new RouteStop(2, new String("B"), t(8, 30), t(8, 35));
        assertTrue(run.matches(sameContent));
    }

    @Test
    void withDelayShiftsActualButKeepsPlanned() {
        RunStop run = RunStop.scheduled(new RouteStop(2, "B", t(8, 30), t(8, 35)));
        RunStop late = run.withDelay(10);
        assertEquals(t(8, 40), late.actualArrival());
        assertEquals(t(8, 45), late.actualDeparture());
        assertEquals(t(8, 30), late.plannedArrival());
        assertEquals(10, late.delayMinutes());
        assertEquals(0, run.delayMinutes());
    }

    @Test
    void withDelayIsAbsoluteNotCumulative() {
        RunStop run = RunStop.scheduled(new RouteStop(2, "B", t(8, 30), t(8, 35)));
        assertEquals(5, run.withDelay(10).withDelay(5).delayMinutes());
    }

    @Test
    void firstStopMeasuresDelayAtDeparture() {
        RunStop first = RunStop.scheduled(new RouteStop(1, "A", null, t(8, 0))).withDelay(7);
        assertEquals(null, first.actualArrival());
        assertEquals(t(8, 7), first.actualDeparture());
        assertEquals(7, first.delayMinutes());
    }

    @Test
    void lastStopMeasuresDelayAtArrival() {
        RunStop last = RunStop.scheduled(new RouteStop(3, "C", t(9, 10), null)).withDelay(4);
        assertEquals(null, last.actualDeparture());
        assertEquals(4, last.delayMinutes());
    }

    @Test
    void delayPastEndOfDayThrowsAndLeavesOriginalUntouched() {
        RunStop run = RunStop.scheduled(new RouteStop(2, "B", t(23, 50), t(23, 55)));
        assertThrows(DayOverflowException.class, () -> run.withDelay(10));
        assertEquals(0, run.delayMinutes());
        assertEquals(t(23, 59), run.withDelay(4).actualDeparture());
    }
}