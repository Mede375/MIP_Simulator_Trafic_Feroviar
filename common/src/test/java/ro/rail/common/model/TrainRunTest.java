package ro.rail.common.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static ro.rail.common.model.TestFixtures.t;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class TrainRunTest {

    private static final LocalDate DAY = LocalDate.of(2026, 12, 7);

    @Test
    void scheduledRunHasOneRunStopPerRouteStopWithZeroDelay() {
        Train train = TestFixtures.train();
        TrainRun run = TrainRun.scheduled(train, DAY);
        assertEquals(3, run.stops().size());
        for (int i = 0; i < 3; i++) {
            assertEquals(train.stops().get(i).seq(), run.stops().get(i).seq());
            assertEquals(train.stops().get(i).stationId(), run.stops().get(i).stationId());
            assertEquals(0, run.stops().get(i).delayMinutes());
        }
    }

    @Test
    void rejectsWrongNumberOfStops() {
        Train train = TestFixtures.train();
        List<RunStop> two = new ArrayList<>(TrainRun.scheduled(train, DAY).stops().subList(0, 2));
        assertThrows(IllegalArgumentException.class, () -> new TrainRun(train, DAY, two));
    }

    @Test
    void rejectsRunStopThatDoesNotMatchRouteStop() {
        Train train = TestFixtures.train();
        List<RunStop> stops = new ArrayList<>(TrainRun.scheduled(train, DAY).stops());
        stops.set(1, RunStop.scheduled(new RouteStop(2, "Z", t(8, 30), t(8, 35))));
        assertThrows(IllegalArgumentException.class, () -> new TrainRun(train, DAY, stops));
    }

    @Test
    void rejectsRunStopsInWrongOrder() {
        Train train = TestFixtures.train();
        List<RunStop> stops = new ArrayList<>(TrainRun.scheduled(train, DAY).stops());
        RunStop tmp = stops.get(0);
        stops.set(0, stops.get(1));
        stops.set(1, tmp);
        assertThrows(IllegalArgumentException.class, () -> new TrainRun(train, DAY, stops));
    }

    @Test
    void stopAtReturnsBySeq() {
        TrainRun run = TrainRun.scheduled(TestFixtures.train(), DAY);
        assertEquals("B", run.stopAt(2).stationId());
        assertThrows(IllegalArgumentException.class, () -> run.stopAt(0));
        assertThrows(IllegalArgumentException.class, () -> run.stopAt(4));
    }

    @Test
    void rejectsNulls() {
        Train train = TestFixtures.train();
        assertThrows(IllegalArgumentException.class, () -> new TrainRun(null, DAY, List.of()));
        assertThrows(IllegalArgumentException.class, () -> new TrainRun(train, null, List.of()));
        assertThrows(IllegalArgumentException.class, () -> new TrainRun(train, DAY, null));
    }
}