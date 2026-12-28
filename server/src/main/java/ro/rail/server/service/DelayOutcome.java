package ro.rail.server.service;

import java.util.Objects;
import ro.rail.common.model.DelayEvent;
import ro.rail.common.model.TrainRun;

/** Rezultatul unei întârzieri introduse: evenimentul înregistrat și circulația recalculată. */
public record DelayOutcome(DelayEvent event, TrainRun run) {

    public DelayOutcome {
        Objects.requireNonNull(event, "event");
        Objects.requireNonNull(run, "run");
    }
}