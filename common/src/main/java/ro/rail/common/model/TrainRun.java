package ro.rail.common.model;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

/**
 * Circulația unui tren într-o zi. Are câte un {@link RunStop} pentru fiecare {@link RouteStop}
 * al trenului, în aceeași ordine. Clasa nu accesează baza de date.
 */
public record TrainRun(Train train, LocalDate date, List<RunStop> stops) {

    public TrainRun {
        if (train == null) {
            throw new IllegalArgumentException("Trenul nu poate fi null");
        }
        if (date == null) {
            throw new IllegalArgumentException("Data nu poate fi null");
        }
        if (stops == null) {
            throw new IllegalArgumentException("Opririle nu pot fi null");
        }
        stops = List.copyOf(stops);
        if (stops.size() != train.stops().size()) {
            throw new IllegalArgumentException(
                    "Circulația are " + stops.size() + " opriri, traseul are " + train.stops().size());
        }
        for (int i = 0; i < stops.size(); i++) {
            if (!stops.get(i).matches(train.stops().get(i))) {
                throw new IllegalArgumentException(
                        "RunStop-ul de pe poziția " + (i + 1) + " nu corespunde opririi din traseu");
            }
        }
    }

    /** Circulația unei zile, fără nicio întârziere. */
    public static TrainRun scheduled(Train train, LocalDate date) {
        List<RunStop> runStops = new ArrayList<>();
        for (RouteStop routeStop : train.stops()) {
            runStops.add(RunStop.scheduled(routeStop));
        }
        return new TrainRun(train, date, runStops);
    }

    /** Oprirea cu seq-ul dat (1..n). */
    public RunStop stopAt(int seq) {
        if (seq < 1 || seq > stops.size()) {
            throw new IllegalArgumentException("seq invalid: " + seq);
        }
        return stops.get(seq - 1);
    }
}