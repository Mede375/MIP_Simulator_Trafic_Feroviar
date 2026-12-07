package ro.rail.common.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static ro.rail.common.model.TestFixtures.t;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class TrainTest {

    @Test
    void acceptsValidRoute() {
        Train train = TestFixtures.train();
        assertEquals(3, train.stops().size());
        assertFalse(train.stopAt(1).hasArrival());
        assertTrue(train.stopAt(1).hasDeparture());
        assertTrue(train.stopAt(2).hasArrival() && train.stopAt(2).hasDeparture());
        assertTrue(train.stopAt(3).hasArrival());
        assertFalse(train.stopAt(3).hasDeparture());
    }

    @Test
    void firstStopCannotHaveArrival() {
        List<RouteStop> stops = List.of(
                new RouteStop(1, 10, t(7, 50), t(8, 0)),
                new RouteStop(2, 20, t(8, 30), null));
        assertThrows(IllegalArgumentException.class, () -> new Train(1, "T", stops));
    }

    @Test
    void lastStopCannotHaveDeparture() {
        List<RouteStop> stops = List.of(
                new RouteStop(1, 10, null, t(8, 0)),
                new RouteStop(2, 20, t(8, 30), t(8, 40)));
        assertThrows(IllegalArgumentException.class, () -> new Train(1, "T", stops));
    }

    @Test
    void middleStopNeedsArrivalAndDeparture() {
        List<RouteStop> stops = List.of(
                new RouteStop(1, 10, null, t(8, 0)),
                new RouteStop(2, 20, t(8, 30), null),
                new RouteStop(3, 30, t(9, 0), null));
        assertThrows(IllegalArgumentException.class, () -> new Train(1, "T", stops));
    }

    @Test
    void needsAtLeastTwoStops() {
        List<RouteStop> one = List.of(new RouteStop(1, 10, null, t(8, 0)));
        assertThrows(IllegalArgumentException.class, () -> new Train(1, "T", one));
        assertThrows(IllegalArgumentException.class, () -> new Train(1, "T", List.of()));
    }

    @Test
    void seqMustBeConsecutiveFromOne() {
        List<RouteStop> gap = List.of(
                new RouteStop(1, 10, null, t(8, 0)),
                new RouteStop(3, 30, t(9, 0), null));
        assertThrows(IllegalArgumentException.class, () -> new Train(1, "T", gap));
        List<RouteStop> startsAtTwo = List.of(
                new RouteStop(2, 10, null, t(8, 0)),
                new RouteStop(3, 30, t(9, 0), null));
        assertThrows(IllegalArgumentException.class, () -> new Train(1, "T", startsAtTwo));
    }

    @Test
    void timesCannotGoBackwards() {
        List<RouteStop> stops = List.of(
                new RouteStop(1, 10, null, t(8, 0)),
                new RouteStop(2, 20, t(7, 59), t(8, 5)),
                new RouteStop(3, 30, t(9, 0), null));
        assertThrows(IllegalArgumentException.class, () -> new Train(1, "T", stops));
    }

    @Test
    void routeStopRejectsArrivalAfterDeparture() {
        assertThrows(IllegalArgumentException.class, () -> new RouteStop(2, 20, t(8, 40), t(8, 30)));
        assertThrows(IllegalArgumentException.class, () -> new RouteStop(2, 20, null, null));
    }

    @Test
    void stopsListIsDefensivelyCopiedAndUnmodifiable() {
        List<RouteStop> mutable = new ArrayList<>(TestFixtures.threeStops());
        Train train = new Train(1, "T", mutable);
        mutable.clear();
        assertEquals(3, train.stops().size());
        assertThrows(UnsupportedOperationException.class, () -> train.stops().clear());
    }

    @Test
    void findsSeqOfStation() {
        Train train = TestFixtures.train();
        assertEquals(2, train.seqOfStation(20));
        assertEquals(-1, train.seqOfStation(99));
    }

    @Test
    void stopAtRejectsOutOfRange() {
        Train train = TestFixtures.train();
        assertThrows(IllegalArgumentException.class, () -> train.stopAt(0));
        assertThrows(IllegalArgumentException.class, () -> train.stopAt(4));
    }

    @Test
    void rejectsInvalidIdOrName() {
        assertThrows(IllegalArgumentException.class, () -> new Train(0, "T", TestFixtures.threeStops()));
        assertThrows(IllegalArgumentException.class, () -> new Train(1, " ", TestFixtures.threeStops()));
        assertThrows(IllegalArgumentException.class, () -> new Train(1, "T", null));
    }
}