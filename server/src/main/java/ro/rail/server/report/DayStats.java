package ro.rail.server.report;

import java.time.LocalDate;
import java.util.Objects;

/** Indicatorii unei singure zile din perioada raportului. */
public record DayStats(LocalDate date, PunctualityStats stats) {

    public DayStats {
        Objects.requireNonNull(date, "date");
        Objects.requireNonNull(stats, "stats");
    }
}