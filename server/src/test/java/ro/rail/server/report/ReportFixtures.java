package ro.rail.server.report;

import java.time.LocalDate;
import java.util.List;
import ro.rail.common.model.Conflict;
import ro.rail.common.model.DayTime;
import ro.rail.common.model.RouteStop;
import ro.rail.common.model.Train;
import ro.rail.common.model.TrainRun;

/** Date de test comune: trenuri simple A -> B și circulații cu o anumită întârziere la destinație. */
final class ReportFixtures {

    private ReportFixtures() {
    }

    static Train train(String id, String name) {
        return new Train(id, name, List.of(
                new RouteStop(1, "A", null, DayTime.of(8, 0)),
                new RouteStop(2, "B", DayTime.of(10, 0), null)));
    }

    /** Circulația trenului în ziua dată, cu {@code delay} minute întârziere la destinație (și doar acolo). */
    static TrainRun run(String id, LocalDate date, int delay) {
        TrainRun scheduled = TrainRun.scheduled(train(id, null), date);
        return new TrainRun(scheduled.train(), date,
                List.of(scheduled.stops().get(0), scheduled.stops().get(1).withDelay(delay)));
    }

    static Conflict conflict(String trainId, LocalDate date) {
        return new Conflict("B", trainId, date, 2, DayTime.of(10, 0), DayTime.of(10, 4));
    }
}