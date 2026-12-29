package ro.rail.server.service;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.locks.ReentrantReadWriteLock;
import java.util.function.Supplier;
import java.util.logging.Level;
import java.util.logging.Logger;
import ro.rail.common.model.Conflict;
import ro.rail.common.model.DayOverflowException;
import ro.rail.common.model.DayTime;
import ro.rail.common.model.DelayEvent;
import ro.rail.common.model.DelayType;
import ro.rail.common.model.RunStop;
import ro.rail.common.model.TrainRun;
import ro.rail.server.command.CommandException;

/**
 * Singurul punct prin care se citește și se modifică starea circulației zilei curente.
 *
 * <p>La {@link #start()} circulația zilei curente se încarcă din baza de date într-o copie în memorie
 * ({@link DaySnapshot}, imuabilă). Accesul este protejat de un {@link ReentrantReadWriteLock}:
 * <ul>
 *   <li>citirile ({@link #snapshot()}, {@link #currentDate()}, {@link #runs()}, {@link #run(String)}) iau
 *       lock-ul de citire și pot rula în paralel;</li>
 *   <li>modificările ({@link #start()}, {@link #advanceDay()}, {@link #addDelay}) iau lock-ul de scriere și
 *       sunt exclusive.</li>
 * </ul>
 * Starea din memorie se înlocuiește doar după ce scrierea în baza de date a reușit; la orice eroare
 * rămâne cea veche (și baza de date nu s-a schimbat, fiindcă {@link RunStore} e atomic).
 *
 * <p>Ceasul ({@link SimulationClock}) se primește din exterior, deci poate fi înlocuit în teste.
 * Propagarea întârzierilor o face {@link DelayPropagator}; {@link #previewDelay(String, int, int)} arată
 * rezultatul fără să schimbe starea. Dacă primește un {@link ConflictResolver}, după fiecare întârziere
 * manuală se rezolvă și conflictele de capacitate din gări, iar efectele lor se scriu în aceeași tranzacție.
 */
public final class SimulationService {

    private static final Logger LOG = Logger.getLogger(SimulationService.class.getName());

    private final RunStore store;
    private final SimulationClock clock;
    private final DelayPropagator propagator;
    private final ConflictResolver resolver; // null = fără verificarea conflictelor
    private final ReentrantReadWriteLock lock = new ReentrantReadWriteLock();
    private DaySnapshot state; // null până la start(); protejat de lock

    public SimulationService(RunStore store, SimulationClock clock) {
        this(store, clock, new DelayPropagator());
    }

    public SimulationService(RunStore store, SimulationClock clock, DelayPropagator propagator) {
        this(store, clock, propagator, null);
    }

    /** Cu {@code resolver} nenul, fiecare întârziere manuală este urmată de rezolvarea conflictelor. */
    public SimulationService(RunStore store, SimulationClock clock, DelayPropagator propagator,
                             ConflictResolver resolver) {
        this.store = Objects.requireNonNull(store, "store");
        this.clock = Objects.requireNonNull(clock, "clock");
        this.propagator = Objects.requireNonNull(propagator, "propagator");
        this.resolver = resolver;
    }

    /**
     * Încarcă (sau reîncarcă) din baza de date circulația zilei curente.
     *
     * @throws IllegalStateException dacă baza nu are o zi curentă; starea anterioară rămâne neschimbată
     */
    public void start() {
        lock.writeLock().lock();
        try {
            state = store.loadCurrentDay();
        } finally {
            lock.writeLock().unlock();
        }
    }

    /**
     * Apelată după ce s-a schimbat rețeaua (tren nou, traseu schimbat, tren șters, capacitate modificată):
     * reîncarcă ziua din baza de date și rulează din nou verificarea conflictelor pe toată ziua. Conflictele
     * găsite se scriu atomic (cu întârzierile lor), iar starea din memorie primește circulațiile rezolvate.
     *
     * <p>Fără {@link ConflictResolver} doar reîncarcă. Dacă rezolvarea ar depăși 23:59, modificarea rețelei
     * rămâne (e deja salvată), starea din memorie rămâne cea din baza de date, iar situația se loghează.
     *
     * @return conflictele nou găsite (listă goală dacă ziua e fără conflicte)
     * @throws IllegalStateException               dacă baza nu are o zi curentă
     * @throws ro.rail.server.db.DatabaseException la eroare SQL; memoria rămâne la starea din baza de date
     */
    public List<Conflict> refreshAfterChange() {
        lock.writeLock().lock();
        try {
            DaySnapshot loaded = store.loadCurrentDay();
            state = loaded;
            if (resolver == null) {
                return List.of();
            }
            Map<String, Integer> capacities = store.stationCapacities();
            ConflictResolver.Resolution resolution;
            try {
                resolution = resolver.resolve(loaded.runs(), capacities);
            } catch (DayOverflowException e) {
                LOG.log(Level.WARNING, "Verificarea conflictelor după schimbarea rețelei a depășit ziua: {0}",
                        e.getMessage());
                return List.of();
            }
            if (resolution.conflicts().isEmpty()) {
                return List.of();
            }
            List<TrainRun> changed = new ArrayList<>();
            for (int i = 0; i < resolution.runs().size(); i++) {
                if (!resolution.runs().get(i).equals(loaded.runs().get(i))) {
                    changed.add(resolution.runs().get(i));
                }
            }
            store.applyConflicts(changed, resolution.conflicts(), capacities);
            state = new DaySnapshot(loaded.date(), resolution.runs());
            return resolution.conflicts();
        } finally {
            lock.writeLock().unlock();
        }
    }

    public boolean isStarted() {
        return read(() -> state != null);
    }

    /** Starea coerentă a zilei curente: data și circulațiile ei. */
    public DaySnapshot snapshot() {
        return read(this::requireState);
    }

    public LocalDate currentDate() {
        return snapshot().date();
    }

    /** Circulațiile zilei curente (listă nemodificabilă), ordonate după id-ul trenului. */
    public List<TrainRun> runs() {
        return snapshot().runs();
    }

    public Optional<TrainRun> run(String trainId) {
        return snapshot().run(trainId);
    }

    /**
     * Circulația trenului așa cum ar arăta după o întârziere de {@code minutes} la oprirea {@code seq}.
     * Nu modifică starea din memorie și nu scrie nimic (citire sub lock de citire): rezultatul îl folosește
     * ADD_DELAY ca „copie de lucru”, pe care o înlocuiește în stare abia după ce scrierea în baza de date a
     * reușit.
     *
     * @throws IllegalArgumentException dacă trenul nu are circulație în ziua curentă, {@code seq} nu există
     *                                  sau {@code minutes <= 0}
     * @throws ro.rail.common.model.DayOverflowException dacă o oră ar depăși 23:59
     */
    public TrainRun previewDelay(String trainId, int seq, int minutes) {
        return read(() -> {
            TrainRun run = requireState().run(trainId).orElseThrow(() -> new IllegalArgumentException(
                    "Trenul " + trainId + " nu are circulație în ziua curentă"));
            return propagator.propagate(run, seq, minutes);
        });
    }

    /**
     * Introduce manual o întârziere și o propagă pe opririle următoare ale trenului.
     *
     * <p>Sub lock de scriere: se validează trenul, gara și momentul, se calculează circulația nouă pe o
     * copie de lucru, se scrie în baza de date (o singură tranzacție: {@code run_stop} și
     * {@code delay_event}) și abia după commit copia înlocuiește starea din memorie. La orice eroare
     * (inclusiv SQL) starea din memorie și baza de date rămân neschimbate.
     *
     * <p>Dacă serviciul are un {@link ConflictResolver}, după propagare se recalculează toată ziua: trenurile
     * care găsesc o gară plină (inclusiv alte trenuri decât cel întârziat) primesc întârziere suplimentară, iar
     * conflictele se scriu în aceeași tranzacție. Dacă o întârziere din conflict ar depăși 23:59, comanda se
     * respinge cu {@code DayOverflowException}, fără nicio modificare.
     *
     * <p>Momentul e valid dacă trenul nu a plecat încă din gara respectivă (ora curentă a simulării nu
     * depășește plecarea efectivă; la ultima oprire, sosirea efectivă).
     *
     * @param trainId   id-ul trenului
     * @param stationId gara în care apare întârzierea (trebuie să fie pe traseul trenului)
     * @param minutes   minute, strict pozitive
     * @param userId    utilizatorul care o introduce
     * @throws CommandException {@code NOT_FOUND} (tren fără circulație azi), {@code VALIDATION} (gară care nu
     *                          e pe traseu, minute nepozitive, tren plecat deja din gară)
     * @throws ro.rail.common.model.DayOverflowException dacă o oră ar depăși 23:59
     * @throws ro.rail.server.db.DatabaseException       la eroare SQL
     */
    public DelayOutcome addDelay(String trainId, String stationId, int minutes, long userId) {
        lock.writeLock().lock();
        try {
            DaySnapshot current = requireState();
            TrainRun run = current.run(trainId).orElseThrow(() -> CommandException.notFound(
                    "Trenul " + trainId + " nu are circulație în ziua curentă"));
            String station = stationId == null ? "" : stationId.trim();
            RunStop stop = run.stops().stream()
                    .filter(s -> s.stationId().equals(station))
                    .findFirst()
                    .orElseThrow(() -> CommandException.validation("Gara " + stationId
                            + " nu face parte din traseul trenului " + run.train().id()));
            if (minutes <= 0) {
                throw CommandException.validation("Întârzierea trebuie să fie pozitivă, primit: " + minutes);
            }
            DayTime reference = stop.actualDeparture() != null ? stop.actualDeparture() : stop.actualArrival();
            DayTime now = clock.now();
            if (now.compareTo(reference) > 0) {
                throw CommandException.validation("Trenul " + run.train().id() + " a plecat deja din gara "
                        + station + " la " + reference.format() + " (acum este " + now.format() + ")");
            }

            TrainRun updated = propagator.propagate(run, stop.seq(), minutes); // poate arunca DayOverflow
            DelayEvent event = new DelayEvent(
                    run.train().id(), run.date(), stop.seq(), station, minutes, DelayType.MANUAL);

            if (resolver == null) {
                store.applyDelay(updated, event, userId); // la eroare SQL nu se schimbă nimic
                state = replaceRun(current, updated);
                return new DelayOutcome(event, updated);
            }

            // Cu conflicte: se recalculează toată ziua pe o copie de lucru (DayOverflow respinge comanda),
            // se scrie totul atomic și abia apoi copia înlocuiește starea din memorie.
            Map<String, Integer> capacities = store.stationCapacities();
            DaySnapshot candidate = replaceRun(current, updated);
            ConflictResolver.Resolution resolution = resolver.resolve(candidate.runs(), capacities);
            List<TrainRun> changed = new ArrayList<>();
            for (int i = 0; i < resolution.runs().size(); i++) {
                if (!resolution.runs().get(i).equals(current.runs().get(i))) {
                    changed.add(resolution.runs().get(i));
                }
            }
            store.applyChange(new DelayChange(event, userId, changed, resolution.conflicts(), capacities));

            DaySnapshot resolved = new DaySnapshot(current.date(), resolution.runs());
            state = resolved;
            TrainRun finalRun = resolved.run(run.train().id()).orElseThrow();
            return new DelayOutcome(event, finalRun, resolution.conflicts());
        } finally {
            lock.writeLock().unlock();
        }
    }

    private static DaySnapshot replaceRun(DaySnapshot snapshot, TrainRun updated) {
        List<TrainRun> runs = new ArrayList<>(snapshot.runs().size());
        for (TrainRun r : snapshot.runs()) {
            runs.add(r.train().id().equals(updated.train().id()) ? updated : r);
        }
        return new DaySnapshot(snapshot.date(), runs);
    }

    /** Ora curentă a simulării, după ceasul primit la construire. */
    public DayTime now() {
        return clock.now();
    }

    /**
     * Trece la ziua următoare: generează circulațiile ei, mută data curentă, încarcă ziua nouă și
     * repune ceasul simulării la 00:00. La eroare, data, circulațiile și ceasul rămân neschimbate.
     *
     * @return noua dată curentă
     */
    public LocalDate advanceDay() {
        lock.writeLock().lock();
        try {
            requireState();
            DaySnapshot next = store.advanceDay();
            state = next;
            clock.setNow(DayTime.ofMinutes(0));
            return next.date();
        } finally {
            lock.writeLock().unlock();
        }
    }

    /** Lock-ul intern, vizibil doar pentru teste. */
    ReentrantReadWriteLock lock() {
        return lock;
    }

    private <T> T read(Supplier<T> action) {
        lock.readLock().lock();
        try {
            return action.get();
        } finally {
            lock.readLock().unlock();
        }
    }

    private DaySnapshot requireState() {
        if (state == null) {
            throw new IllegalStateException("Simularea nu a fost pornită; apelați start() mai întâi");
        }
        return state;
    }
}