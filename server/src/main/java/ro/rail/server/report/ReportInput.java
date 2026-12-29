package ro.rail.server.report;

import java.time.LocalDate;
import java.util.List;
import java.util.Objects;

/**
 * Datele brute ale unei perioade, citite dintr-o singură privire coerentă: prima și ultima zi a ferestrei
 * (ultima este ziua curentă a simulării) și zilele care au circulații, în ordine cronologică.
 */
public record ReportInput(LocalDate from, LocalDate to, List<DayRecords> days) {

    public ReportInput {
        Objects.requireNonNull(from, "from");
        Objects.requireNonNull(to, "to");
        if (to.isBefore(from)) {
            throw new IllegalArgumentException("Perioadă inversată: " + from + " - " + to);
        }
        days = List.copyOf(Objects.requireNonNull(days, "days"));
    }
}