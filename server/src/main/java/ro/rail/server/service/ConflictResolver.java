package ro.rail.server.service;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.PriorityQueue;
import java.util.Set;
import ro.rail.common.model.Conflict;
import ro.rail.common.model.DayTime;
import ro.rail.common.model.RunStop;
import ro.rail.common.model.TrainRun;

/**
 * Detectează sosirile într-o gară cu toate liniile ocupate și le rezolvă după regula deterministă din
 * {@code docs/ocupare-linii-si-prioritate.md}: trenul care ajunge primul își păstrează linia, iar cel
 * care găsește gara plină primește întârziere suplimentară, exact cât să încapă pe o linie.
 *
 * <p>Evenimentele (câte unul pentru fiecare oprire a fiecărui tren) se procesează global, în ordinea
 * cheii: ora efectivă, apoi întârzierea mai mare, apoi id-ul trenului, apoi {@code seq}. Fiecare oprire
 * ocupă o linie pe {@code [sosire, plecare)} (minim un minut); ocuparea se înregistrează imediat ce
 * oprirea este procesată, deci un loc acordat în urma unui conflict este garantat trenului respectiv.
 * Întârzierea suplimentară se propagă, prin {@link DelayPropagator}, pe oprirea respectivă și pe cele
 * următoare; se procesează apoi mai departe cu orele noi.
 *
 * <p>Terminare: fiecare oprire se procesează o singură dată, iar timpul doar crește și e mărginit de
 * 23:59; dacă o oră ar depăși ziua, se aruncă {@link ro.rail.common.model.DayOverflowException} și nu se
 * întoarce nimic. Clasa nu are stare, iar circulațiile primite nu se modifică (sunt imuabile).
 */
public final class ConflictResolver {

    /**
     * Rezultatul rezolvării.
     *
     * @param runs      circulațiile cu întârzierile suplimentare incluse, în ordinea listei primite
     * @param conflicts conflictele detectate, în ordinea în care au fost rezolvate
     */
    public record Resolution(List<TrainRun> runs, List<Conflict> conflicts) {

        public Resolution {
            runs = List.copyOf(runs);
            conflicts = List.copyOf(conflicts);
        }
    }

    /** Un eveniment: oprirea {@code seq} a circulației cu indexul {@code runIndex}. */
    private record Event(int time, int delay, String trainId, int seq, int runIndex) {
    }

    private static final Comparator<Event> PRIORITY = Comparator
            .comparingInt(Event::time)
            .thenComparing(Comparator.comparingInt(Event::delay).reversed())
            .thenComparing(Event::trainId)
            .thenComparingInt(Event::seq);

    private final DelayPropagator propagator;

    public ConflictResolver() {
        this(new DelayPropagator());
    }

    public ConflictResolver(DelayPropagator propagator) {
        this.propagator = Objects.requireNonNull(propagator, "propagator");
    }

    /**
     * @param runs       circulațiile aceleiași zile (id-uri de tren distincte)
     * @param capacities numărul de linii al fiecărei gări de pe traseele trenurilor (id gară → linii)
     * @throws IllegalArgumentException                  dacă datele sunt inconsistente: zile diferite, trenuri
     *                                                   duplicate, gară fără capacitate sau cu capacitate &lt; 1
     * @throws ro.rail.common.model.DayOverflowException dacă o sosire sau o plecare ar depăși 23:59
     */
    public Resolution resolve(List<TrainRun> runs, Map<String, Integer> capacities) {
        Objects.requireNonNull(runs, "runs");
        Objects.requireNonNull(capacities, "capacities");
        validate(runs, capacities);

        List<TrainRun> current = new ArrayList<>(runs);
        Map<String, StationOccupancy> occupancies = new HashMap<>();
        List<Conflict> conflicts = new ArrayList<>();
        PriorityQueue<Event> queue = new PriorityQueue<>(PRIORITY);
        for (int i = 0; i < current.size(); i++) {
            queue.add(eventOf(current.get(i), 1, i));
        }

        while (!queue.isEmpty()) {
            Event event = queue.poll();
            TrainRun run = current.get(event.runIndex());
            RunStop stop = run.stopAt(event.seq());
            StationOccupancy occupancy = occupancies.computeIfAbsent(
                    stop.stationId(), id -> new StationOccupancy(capacities.get(id)));

            int wanted = event.time();
            int duration = occupationEnd(stop) - wanted;
            int from = wanted;

            if (occupancy.firstFreeLine(wanted, wanted + duration).isEmpty()) {
                int granted = occupancy.earliestRelease(wanted);
                while (occupancy.firstFreeLine(granted, granted + duration).isEmpty()) {
                    granted = occupancy.earliestRelease(granted + 1);
                }
                TrainRun delayed = propagator.propagate(run, event.seq(), granted - wanted); // DayOverflow
                conflicts.add(new Conflict(stop.stationId(), run.train().id(), run.date(), event.seq(),
                        DayTime.ofMinutes(wanted), DayTime.ofMinutes(granted)));
                current.set(event.runIndex(), delayed);
                from = granted;
            }

            int line = occupancy.firstFreeLine(from, from + duration).orElseThrow();
            occupancy.occupy(line, from, from + duration);

            if (event.seq() < run.stops().size()) {
                queue.add(eventOf(current.get(event.runIndex()), event.seq() + 1, event.runIndex()));
            }
        }
        return new Resolution(current, conflicts);
    }

    private static Event eventOf(TrainRun run, int seq, int runIndex) {
        RunStop stop = run.stopAt(seq);
        return new Event(eventTime(stop), stop.delayMinutes(), run.train().id(), seq, runIndex);
    }

    /** Sosirea; la prima oprire, care nu are sosire, plecarea. */
    private static int eventTime(RunStop stop) {
        return stop.actualArrival() != null
                ? stop.actualArrival().getMinutes()
                : stop.actualDeparture().getMinutes();
    }

    /** Sfârșitul (exclusiv) ocupării: plecarea, dar cel puțin un minut după început. */
    private static int occupationEnd(RunStop stop) {
        int start = eventTime(stop);
        if (stop.actualArrival() != null && stop.actualDeparture() != null) {
            return Math.max(stop.actualDeparture().getMinutes(), start + 1);
        }
        return start + 1;
    }

    private static void validate(List<TrainRun> runs, Map<String, Integer> capacities) {
        LocalDate date = null;
        Set<String> trainIds = new HashSet<>();
        for (TrainRun run : runs) {
            Objects.requireNonNull(run, "run");
            if (date == null) {
                date = run.date();
            } else if (!date.equals(run.date())) {
                throw new IllegalArgumentException(
                        "Circulațiile trebuie să fie din aceeași zi: " + date + " și " + run.date());
            }
            if (!trainIds.add(run.train().id())) {
                throw new IllegalArgumentException("Trenul " + run.train().id() + " apare de două ori");
            }
            for (RunStop stop : run.stops()) {
                Integer lines = capacities.get(stop.stationId());
                if (lines == null) {
                    throw new IllegalArgumentException("Gara " + stop.stationId() + " nu are capacitate definită");
                }
                if (lines < 1) {
                    throw new IllegalArgumentException(
                            "Gara " + stop.stationId() + " trebuie să aibă cel puțin o linie, primit: " + lines);
                }
            }
        }
    }
}