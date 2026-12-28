package ro.rail.server.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import ro.rail.common.model.DayTime;
import ro.rail.common.model.RouteStop;
import ro.rail.common.model.Train;
import ro.rail.common.model.TrainRun;

class SimulationServiceTest {

    private static final LocalDate DAY1 = LocalDate.of(2026, 12, 7);

    /** Sursă în memorie: aceleași trenuri în fiecare zi, cu opțiuni de eșec și de blocare. */
    private static final class FakeStore implements RunStore {
        LocalDate date = DAY1;
        boolean initialized = true;
        boolean failNext;
        CountDownLatch blockAdvance; // dacă nu e null, advanceDay() așteaptă la el
        CountDownLatch insideAdvance = new CountDownLatch(1);
        final List<Train> trains = List.of(train("R2002", 9), train("IR1621", 8));

        private DaySnapshot snapshotOf(LocalDate d) {
            List<TrainRun> runs = new ArrayList<>();
            trains.stream().sorted((a, b) -> a.id().compareTo(b.id()))
                    .forEach(t -> runs.add(TrainRun.scheduled(t, d)));
            return new DaySnapshot(d, runs);
        }

        @Override
        public DaySnapshot loadCurrentDay() {
            if (!initialized) {
                throw new IllegalStateException("Baza de date nu are o zi curentă");
            }
            if (failNext) {
                failNext = false;
                throw new IllegalStateException("eroare simulată la încărcare");
            }
            return snapshotOf(date);
        }

        @Override
        public DaySnapshot advanceDay() {
            insideAdvance.countDown();
            if (blockAdvance != null) {
                try {
                    blockAdvance.await(10, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
            if (failNext) {
                failNext = false;
                throw new IllegalStateException("eroare simulată la avansare");
            }
            date = date.plusDays(1);
            return snapshotOf(date);
        }
    }

    private static Train train(String id, int hour) {
        return new Train(id, null, List.of(
                new RouteStop(1, "BRV", null, DayTime.of(hour, 0)),
                new RouteStop(2, "BUC", DayTime.of(hour + 2, 30), null)));
    }

    private FakeStore store;
    private ManualSimulationClock clock;
    private SimulationService service;
    private ExecutorService pool;

    @BeforeEach
    void setUp() {
        store = new FakeStore();
        clock = new ManualSimulationClock(DayTime.of(10, 30));
        service = new SimulationService(store, clock);
        pool = Executors.newCachedThreadPool();
    }

    @AfterEach
    void tearDown() {
        pool.shutdownNow();
    }

    @Test
    void startLoadsTheCurrentDayFromTheStore() {
        service.start();

        assertTrue(service.isStarted());
        assertEquals(DAY1, service.currentDate());
        assertEquals(List.of("IR1621", "R2002"), service.runs().stream().map(r -> r.train().id()).toList());
        assertTrue(service.runs().stream().allMatch(r -> r.date().equals(DAY1)));
    }

    @Test
    void runLookupByTrainId() {
        service.start();

        assertEquals("IR1621", service.run("IR1621").orElseThrow().train().id());
        assertEquals("IR1621", service.run("  IR1621 ").orElseThrow().train().id());
        assertEquals(Optional.empty(), service.run("NU-EXISTA"));
        assertEquals(Optional.empty(), service.run(null));
    }

    @Test
    void readingBeforeStartIsAnErrorAndNotStartedIsReported() {
        assertFalse(service.isStarted());
        assertThrows(IllegalStateException.class, service::snapshot);
        assertThrows(IllegalStateException.class, service::currentDate);
        assertThrows(IllegalStateException.class, service::runs);
        assertThrows(IllegalStateException.class, () -> service.run("IR1621"));
        assertThrows(IllegalStateException.class, service::advanceDay);
    }

    @Test
    void startOnAnUninitializedDatabaseFailsClearly() {
        store.initialized = false;

        IllegalStateException e = assertThrows(IllegalStateException.class, service::start);

        assertTrue(e.getMessage().contains("zi curentă"));
        assertFalse(service.isStarted());
    }

    @Test
    void failedReloadKeepsThePreviousState() {
        service.start();
        store.date = DAY1.plusDays(5);
        store.failNext = true;

        assertThrows(IllegalStateException.class, service::start);

        assertEquals(DAY1, service.currentDate());
    }

    @Test
    void startAgainReloadsFromTheStore() {
        service.start();
        store.date = DAY1.plusDays(3);

        service.start();

        assertEquals(DAY1.plusDays(3), service.currentDate());
    }

    @Test
    void returnedRunListIsNotModifiable() {
        service.start();

        assertThrows(UnsupportedOperationException.class, () -> service.runs().clear());
    }

    @Test
    void aSnapshotStaysAsItWasEvenAfterTheDayAdvances() {
        service.start();
        DaySnapshot before = service.snapshot();

        service.advanceDay();

        assertEquals(DAY1, before.date());
        assertTrue(before.runs().stream().allMatch(r -> r.date().equals(DAY1)));
        assertEquals(DAY1.plusDays(1), service.currentDate());
    }

    @Test
    void advanceDayMovesToTheNextDayAndResetsTheClockToMidnight() {
        service.start();

        LocalDate next = service.advanceDay();

        assertEquals(DAY1.plusDays(1), next);
        assertEquals(next, service.currentDate());
        assertTrue(service.runs().stream().allMatch(r -> r.date().equals(next)));
        assertEquals(DayTime.of(0, 0), service.now());
    }

    @Test
    void failedAdvanceLeavesDateRunsAndClockUntouched() {
        service.start();
        DaySnapshot before = service.snapshot();
        store.failNext = true;

        assertThrows(IllegalStateException.class, service::advanceDay);

        assertEquals(before, service.snapshot());
        assertEquals(DayTime.of(10, 30), service.now());
    }

    @Test
    void theClockCanBeReplacedAndIsUsedForNow() {
        assertEquals(DayTime.of(10, 30), service.now());

        clock.setNow(DayTime.of(17, 5));

        assertEquals(DayTime.of(17, 5), service.now());
    }

    @Test
    void constructorRejectsNulls() {
        assertThrows(NullPointerException.class, () -> new SimulationService(null, clock));
        assertThrows(NullPointerException.class, () -> new SimulationService(store, null));
    }

    // ---- lock-uri ----

    @Test
    void readersShareTheReadLock() throws Exception {
        service.start();
        service.lock().readLock().lock(); // un cititor „ocupat”
        try {
            Future<LocalDate> other = pool.submit(service::currentDate);
            assertEquals(DAY1, other.get(2, TimeUnit.SECONDS));
        } finally {
            service.lock().readLock().unlock();
        }
    }

    @Test
    void aWriterWaitsForReadersAndThenRuns() throws Exception {
        service.start();
        service.lock().readLock().lock();
        Future<LocalDate> writer;
        try {
            writer = pool.submit(service::advanceDay);
            assertThrows(TimeoutException.class, () -> writer.get(300, TimeUnit.MILLISECONDS));
        } finally {
            service.lock().readLock().unlock();
        }
        assertEquals(DAY1.plusDays(1), writer.get(2, TimeUnit.SECONDS));
    }

    @Test
    void readersWaitWhileAWriterIsRunningAndThenSeeTheNewState() throws Exception {
        service.start();
        store.blockAdvance = new CountDownLatch(1);
        Future<LocalDate> writer = pool.submit(service::advanceDay);
        assertTrue(store.insideAdvance.await(2, TimeUnit.SECONDS), "scrierea trebuie să fi pornit");

        Future<LocalDate> reader = pool.submit(service::currentDate);
        assertThrows(TimeoutException.class, () -> reader.get(300, TimeUnit.MILLISECONDS));

        store.blockAdvance.countDown();
        assertEquals(DAY1.plusDays(1), writer.get(2, TimeUnit.SECONDS));
        assertEquals(DAY1.plusDays(1), reader.get(2, TimeUnit.SECONDS));
    }

    @Test
    void readersNeverSeeADateThatDoesNotMatchTheRuns() throws Exception {
        service.start();
        AtomicBoolean stop = new AtomicBoolean();
        AtomicBoolean inconsistent = new AtomicBoolean();
        List<Future<?>> readers = new ArrayList<>();
        for (int i = 0; i < 4; i++) {
            readers.add(pool.submit(() -> {
                while (!stop.get()) {
                    DaySnapshot s = service.snapshot();
                    if (s.runs().size() != 2
                            || !s.runs().stream().allMatch(r -> r.date().equals(s.date()))) {
                        inconsistent.set(true);
                    }
                }
            }));
        }
        for (int i = 0; i < 200; i++) {
            service.advanceDay();
        }
        stop.set(true);
        for (Future<?> f : readers) {
            f.get(5, TimeUnit.SECONDS);
        }

        assertFalse(inconsistent.get());
        assertEquals(DAY1.plusDays(200), service.currentDate());
    }
}