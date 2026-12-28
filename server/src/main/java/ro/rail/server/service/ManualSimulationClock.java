package ro.rail.server.service;

import java.util.Objects;
import ro.rail.common.model.DayTime;

/** Ceas controlat manual: ora nu se schimbă decât prin {@link #setNow(DayTime)}. Folosit în teste. */
public final class ManualSimulationClock implements SimulationClock {

    private volatile DayTime now;

    public ManualSimulationClock(DayTime start) {
        this.now = Objects.requireNonNull(start, "start");
    }

    @Override
    public DayTime now() {
        return now;
    }

    @Override
    public void setNow(DayTime time) {
        this.now = Objects.requireNonNull(time, "time");
    }
}