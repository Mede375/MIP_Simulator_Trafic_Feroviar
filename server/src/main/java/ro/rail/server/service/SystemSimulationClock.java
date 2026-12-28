package ro.rail.server.service;

import java.time.Clock;
import java.time.LocalTime;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicInteger;
import ro.rail.common.model.DayTime;

/**
 * Ceas al simulării bazat pe un {@link Clock}: ora simulării este ora clock-ului plus un decalaj.
 * Inițial decalajul este 0 (ora reală); {@link #setNow(DayTime)} îl recalculează, iar de acolo ceasul
 * merge mai departe odată cu cel real. Valoarea este limitată la 00:00–23:59.
 */
public final class SystemSimulationClock implements SimulationClock {

    private final Clock base;
    private final AtomicInteger offsetMinutes = new AtomicInteger();

    public SystemSimulationClock(Clock base) {
        this.base = Objects.requireNonNull(base, "base");
    }

    @Override
    public DayTime now() {
        int minutes = baseMinutes() + offsetMinutes.get();
        return DayTime.ofMinutes(Math.max(0, Math.min(DayTime.MAX_MINUTES, minutes)));
    }

    @Override
    public void setNow(DayTime time) {
        Objects.requireNonNull(time, "time");
        offsetMinutes.set(time.getMinutes() - baseMinutes());
    }

    private int baseMinutes() {
        LocalTime t = LocalTime.now(base);
        return t.getHour() * 60 + t.getMinute();
    }
}