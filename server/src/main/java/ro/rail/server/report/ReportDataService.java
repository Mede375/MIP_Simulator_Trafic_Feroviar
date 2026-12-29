package ro.rail.server.report;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import ro.rail.common.model.Conflict;
import ro.rail.common.model.TrainRun;

/**
 * Calculează {@link ReportData} pentru ziua curentă sau pentru ultima săptămână. Doar citește: nu
 * modifică nicio circulație și nu scrie nimic.
 */
public final class ReportDataService {

    private final ReportSource source;

    public ReportDataService(ReportSource source) {
        this.source = Objects.requireNonNull(source, "source");
    }

    /**
     * @throws IllegalStateException               dacă baza nu are o zi curentă
     * @throws ro.rail.server.db.DatabaseException la eroare de citire
     */
    public ReportData build(ReportPeriod period) {
        Objects.requireNonNull(period, "period");
        ReportInput input = source.load(period);

        List<DayStats> days = new ArrayList<>();
        List<TrainRun> allRuns = new ArrayList<>();
        List<Conflict> allConflicts = new ArrayList<>();
        List<TrainDelay> delayed = new ArrayList<>();
        List<TrainRun> lastDayRuns = List.of();
        for (DayRecords day : input.days()) {
            days.add(new DayStats(day.date(), PunctualityStats.of(day.runs(), day.conflicts().size())));
            allRuns.addAll(day.runs());
            allConflicts.addAll(day.conflicts());
            if (day.date().equals(input.to())) {
                lastDayRuns = day.runs();
            }
            for (TrainRun run : day.runs()) {
                int delay = PunctualityStats.destinationDelay(run);
                if (delay > 0) {
                    delayed.add(delayOf(run, delay));
                }
            }
        }
        delayed.sort(Comparator.comparingInt(TrainDelay::delay).reversed()
                .thenComparing(TrainDelay::date)
                .thenComparing(TrainDelay::trainId));

        PunctualityStats overall = PunctualityStats.of(allRuns, allConflicts.size());
        return new ReportData(period, input.from(), input.to(), overall, days, delayed, allConflicts,
                lastDayRuns);
    }

    private static TrainDelay delayOf(TrainRun run, int delay) {
        int max = run.stops().stream().mapToInt(s -> s.delayMinutes()).max().orElse(0);
        int last = run.stops().size() - 1;
        return new TrainDelay(run.date(), run.train().id(), run.train().name(),
                run.stops().get(0).stationId(), run.stops().get(last).stationId(), delay, max);
    }
}