package ro.rail.server.report;

import java.time.LocalDate;
import java.util.List;
import java.util.Objects;
import ro.rail.common.model.Conflict;
import ro.rail.common.model.TrainRun;

/** Circulațiile și conflictele unei zile, așa cum le dă sursa raportului. */
public record DayRecords(LocalDate date, List<TrainRun> runs, List<Conflict> conflicts) {

    public DayRecords {
        Objects.requireNonNull(date, "date");
        runs = List.copyOf(Objects.requireNonNull(runs, "runs"));
        conflicts = List.copyOf(Objects.requireNonNull(conflicts, "conflicts"));
    }
}