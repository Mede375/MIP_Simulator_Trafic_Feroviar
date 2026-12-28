package ro.rail.server.service;

import java.time.LocalDate;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import ro.rail.common.model.TrainRun;

/**
 * Circulația unei zile, într-o stare coerentă: data și toate circulațiile acelei zile (câte una per tren,
 * ordonate după id-ul trenului). Obiectul este imuabil, deci poate fi citit liber după ce a fost obținut.
 */
public record DaySnapshot(LocalDate date, List<TrainRun> runs) {

    public DaySnapshot {
        Objects.requireNonNull(date, "date");
        runs = List.copyOf(Objects.requireNonNull(runs, "runs"));
    }

    /** Circulația trenului în această zi, dacă există. */
    public Optional<TrainRun> run(String trainId) {
        if (trainId == null) {
            return Optional.empty();
        }
        String id = trainId.trim();
        return runs.stream().filter(r -> r.train().id().equals(id)).findFirst();
    }
}