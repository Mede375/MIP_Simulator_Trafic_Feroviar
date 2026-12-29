package ro.rail.server.report;

import java.time.LocalDate;
import java.util.List;
import java.util.Objects;
import ro.rail.common.model.Conflict;

/**
 * Tot ce are nevoie un raport (Markdown sau PDF) ca să fie scris: perioada, indicatorii pe toată perioada,
 * indicatorii pe zile, trenurile întârziate și conflictele. Nu conține nimic despre formatul de ieșire.
 *
 * @param stats          indicatorii pe toată perioada
 * @param days           indicatorii fiecărei zile cu circulații, în ordine cronologică
 * @param delayedTrains  circulațiile cu întârziere la destinație, cele mai întârziate întâi
 * @param conflicts      conflictele perioadei, în ordine cronologică și apoi în ordinea detectării
 */
public record ReportData(ReportPeriod period, LocalDate from, LocalDate to, PunctualityStats stats,
                         List<DayStats> days, List<TrainDelay> delayedTrains, List<Conflict> conflicts) {

    public ReportData {
        Objects.requireNonNull(period, "period");
        Objects.requireNonNull(from, "from");
        Objects.requireNonNull(to, "to");
        Objects.requireNonNull(stats, "stats");
        days = List.copyOf(Objects.requireNonNull(days, "days"));
        delayedTrains = List.copyOf(Objects.requireNonNull(delayedTrains, "delayedTrains"));
        conflicts = List.copyOf(Objects.requireNonNull(conflicts, "conflicts"));
    }
}