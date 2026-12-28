package ro.rail.server.service;

import java.time.LocalDate;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.locks.ReentrantReadWriteLock;
import java.util.function.Supplier;
import ro.rail.common.model.DayTime;
import ro.rail.common.model.TrainRun;

/**
 * Singurul punct prin care se citește și se modifică starea circulației zilei curente.
 *
 * <p>La {@link #start()} circulația zilei curente se încarcă din baza de date într-o copie în memorie
 * ({@link DaySnapshot}, imuabilă). Accesul este protejat de un {@link ReentrantReadWriteLock}:
 * <ul>
 *   <li>citirile ({@link #snapshot()}, {@link #currentDate()}, {@link #runs()}, {@link #run(String)}) iau
 *       lock-ul de citire și pot rula în paralel;</li>
 *   <li>modificările ({@link #start()}, {@link #advanceDay()}) iau lock-ul de scriere și sunt exclusive.</li>
 * </ul>
 * Starea din memorie se înlocuiește doar după ce scrierea în baza de date a reușit; la orice eroare
 * rămâne cea veche (și baza de date nu s-a schimbat, fiindcă {@link RunStore} e atomic).
 *
 * <p>Ceasul ({@link SimulationClock}) se primește din exterior, deci poate fi înlocuit în teste.
 */
public final class SimulationService {

    private final RunStore store;
    private final SimulationClock clock;
    private final ReentrantReadWriteLock lock = new ReentrantReadWriteLock();
    private DaySnapshot state; // null până la start(); protejat de lock

    public SimulationService(RunStore store, SimulationClock clock) {
        this.store = Objects.requireNonNull(store, "store");
        this.clock = Objects.requireNonNull(clock, "clock");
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