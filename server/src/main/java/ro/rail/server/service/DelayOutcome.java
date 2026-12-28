package ro.rail.server.service;

import java.util.List;
import java.util.Objects;
import ro.rail.common.model.Conflict;
import ro.rail.common.model.DelayEvent;
import ro.rail.common.model.TrainRun;

/**
 * Rezultatul unei întârzieri introduse: evenimentul înregistrat, circulația trenului întârziat (starea
 * finală, inclusiv eventualele întârzieri din conflicte) și conflictele nou apărute, care pot privi și alte
 * trenuri.
 */
public record DelayOutcome(DelayEvent event, TrainRun run, List<Conflict> conflicts) {

    public DelayOutcome {
        Objects.requireNonNull(event, "event");
        Objects.requireNonNull(run, "run");
        conflicts = List.copyOf(Objects.requireNonNull(conflicts, "conflicts"));
    }

    /** Rezultat fără conflicte. */
    public DelayOutcome(DelayEvent event, TrainRun run) {
        this(event, run, List.of());
    }
}