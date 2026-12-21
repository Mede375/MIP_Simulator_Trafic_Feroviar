package ro.rail.common.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static ro.rail.common.model.TestFixtures.t;

import java.util.List;
import org.junit.jupiter.api.Test;

class TrainTest {

    @Test
    void createsTrainAndTrimsIdAndName() {
        Train train = new Train(" IR1501 ", " Intercity ", TestFixtures.threeStops());

        assertEquals("IR1501", train.id());
        assertEquals("Intercity", train.name());
        assertEquals(3, train.stops().size());
    }

    @Test
    void nameIsOptional() {
        Train train = new Train("T1", null, TestFixtures.threeStops());

        assertNull(train.name());
    }

    @Test
    void blankIdOrBlankNameIsRejected() {
        assertThrows(IllegalArgumentException.class, () -> new Train(null, "x", TestFixtures.threeStops()));
        assertThrows(IllegalArgumentException.class, () -> new Train("  ", "x", TestFixtures.threeStops()));
        assertThrows(IllegalArgumentException.class, () -> new Train("T1", "  ", TestFixtures.threeStops()));
    }

    @Test
    void routeMustHaveAtLeastTwoStops() {
        assertThrows(IllegalArgumentException.class, () -> new Train("T1", null, null));
        assertThrows(IllegalArgumentException.class, () -> new Train("T1", null, List.of()));
        assertThrows(IllegalArgumentException.class,
                () -> new Train("T1", null, List.of(new RouteStop(1, "A", null, t(8, 0)))));
    }

    @Test
    void firstStopHasOnlyDepartureAndLastStopOnlyArrival() {
        assertThrows(IllegalArgumentException.class, () -> new Train("T1", null, List.of(
                new RouteStop(1, "A", t(7, 50), t(8, 0)),
                new RouteStop(2, "B", t(9, 0), null))));
        assertThrows(IllegalArgumentException.class, () -> new Train("T1", null, List.of(
                new RouteStop(1, "A", null, t(8, 0)),
                new RouteStop(2, "B", t(9, 0), t(9, 5)))));
    }

    @Test
    void seqMustBeConsecutiveFromOne() {
        assertThrows(IllegalArgumentException.class, () -> new Train("T1", null, List.of(
                new RouteStop(1, "A", null, t(8, 0)),
                new RouteStop(3, "B", t(9, 0), null))));
    }

    @Test
    void timesCannotGoBackwards() {
        assertThrows(IllegalArgumentException.class, () -> new Train("T1", null, List.of(
                new RouteStop(1, "A", null, t(8, 0)),
                new RouteStop(2, "B", t(7, 59), null))));
    }

    @Test
    void stopAtAndSeqOfStationFindStops() {
        Train train = TestFixtures.train();

        assertEquals("B", train.stopAt(2).stationId());
        assertEquals(3, train.seqOfStation("C"));
        assertEquals(-1, train.seqOfStation("Z"));
        assertThrows(IllegalArgumentException.class, () -> train.stopAt(0));
        assertThrows(IllegalArgumentException.class, () -> train.stopAt(4));
    }
}