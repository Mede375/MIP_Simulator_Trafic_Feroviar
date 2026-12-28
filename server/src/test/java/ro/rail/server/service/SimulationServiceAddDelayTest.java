package ro.rail.server.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import ro.rail.common.model.DayOverflowException;
import ro.rail.common.model.DayTime;
import ro.rail.common.model.DelayEvent;
import ro.rail.common.model.DelayType;
import ro.rail.common.model.RouteStop;
import ro.rail.common.model.Train;
import ro.rail.common.model.TrainRun;
import ro.rail.common.protocol.ErrorCode;
import ro.rail.server.command.CommandException;
import ro.rail.server.db.DatabaseException;

/** ADD_DELAY la nivel de serviciu: validări, scriere înaintea înlocuirii stării, atomicitate. */
class SimulationServiceAddDelayTest {

    private static final LocalDate DAY = LocalDate.of(2026, 12, 28);

    /** Sursă care ține minte ce i s-a cerut să scrie și poate refuza scrierea. */
    private static final class RecordingStore implements RunStore {
        final List<TrainRun> written = Collections.synchronizedList(new ArrayList<>());
        final List<DelayEvent> events = Collections.synchronizedList(new ArrayList<>());
        final List<Long> users = Collections.synchronizedList(new ArrayList<>());
        boolean failWrites;
        final List<TrainRun> runs;

        RecordingStore(List<TrainRun> runs) {
            this.runs = runs;
        }

        @Override
        public DaySnapshot loadCurrentDay() {
            return new DaySnapshot(DAY, runs);
        }

        @Override
        public DaySnapshot advanceDay() {
            throw new UnsupportedOperationException();
        }

        @Override
        public void applyDelay(TrainRun updated, DelayEvent event, long userId) {
            if (failWrites) {
                throw new DatabaseException("SQLITE_BUSY simulat");
            }
            written.add(updated);
            events.add(event);
            users.add(userId);
        }
    }

    private static Train train(String id, DayTime lastArrival) {
        return new Train(id, null, List.of(
                new RouteStop(1, "BRV", null, DayTime.of(8, 0)),
                new RouteStop(2, "PLO", DayTime.of(9, 0), DayTime.of(9, 5)),
                new RouteStop(3, "BUC", lastArrival, null)));
    }

    private RecordingStore store;
    private ManualSimulationClock clock;
    private SimulationService service;

    @BeforeEach
    void setUp() {
        store = new RecordingStore(List.of(
                TrainRun.scheduled(train("IR1621", DayTime.of(11, 0)), DAY),
                TrainRun.scheduled(train("R2002", DayTime.of(23, 30)), DAY)));
        clock = new ManualSimulationClock(DayTime.of(7, 0));
        service = new SimulationService(store, clock);
        service.start();
    }

    private static CommandException commandError(Runnable action) {
        return assertThrows(CommandException.class, action::run);
    }

    @Test
    void happyPathPropagatesWritesAndUpdatesTheMemory() {
        DelayOutcome outcome = service.addDelay("IR1621", "PLO", 10, 42L);

        assertEquals(DelayType.MANUAL, outcome.event().type());
        assertEquals(2, outcome.event().seq());
        assertEquals("PLO", outcome.event().stationId());
        assertEquals(10, outcome.event().minutes());
        assertEquals(DayTime.of(11, 10), outcome.run().stopAt(3).actualArrival());
        assertEquals(outcome.run(), service.run("IR1621").orElseThrow());
        assertEquals(0, service.run("IR1621").orElseThrow().stopAt(1).delayMinutes());
        assertEquals(List.of(outcome.run()), store.written);
        assertEquals(List.of(42L), store.users);
        assertEquals(List.of(outcome.event()), store.events);
    }

    @Test
    void otherTrainsAreUntouched() {
        TrainRun other = service.run("R2002").orElseThrow();

        service.addDelay("IR1621", "BRV", 5, 1L);

        assertEquals(other, service.run("R2002").orElseThrow());
        assertEquals(List.of("IR1621", "R2002"), service.runs().stream().map(r -> r.train().id()).toList());
    }

    @Test
    void delaysAccumulate() {
        service.addDelay("IR1621", "PLO", 10, 1L);
        service.addDelay("IR1621", "BUC", 5, 1L);

        assertEquals(15, service.run("IR1621").orElseThrow().stopAt(3).delayMinutes());
        assertEquals(2, store.written.size());
    }

    @Test
    void stationIdIsTrimmed() {
        DelayOutcome outcome = service.addDelay("IR1621", "  PLO ", 3, 1L);

        assertEquals("PLO", outcome.event().stationId());
    }

    @Test
    void unknownTrainIsNotFoundAndNothingIsWritten() {
        CommandException e = commandError(() -> service.addDelay("NU-EXISTA", "PLO", 5, 1L));

        assertEquals(ErrorCode.NOT_FOUND, e.code());
        assertTrue(store.written.isEmpty());
    }

    @Test
    void stationNotOnTheRouteIsValidationError() {
        assertEquals(ErrorCode.VALIDATION, commandError(() -> service.addDelay("IR1621", "CLJ", 5, 1L)).code());
        assertEquals(ErrorCode.VALIDATION, commandError(() -> service.addDelay("IR1621", null, 5, 1L)).code());
        assertEquals(ErrorCode.VALIDATION, commandError(() -> service.addDelay("IR1621", "", 5, 1L)).code());
        assertTrue(store.written.isEmpty());
    }

    @Test
    void minutesMustBePositive() {
        assertEquals(ErrorCode.VALIDATION, commandError(() -> service.addDelay("IR1621", "PLO", 0, 1L)).code());
        assertEquals(ErrorCode.VALIDATION, commandError(() -> service.addDelay("IR1621", "PLO", -4, 1L)).code());
        assertTrue(store.written.isEmpty());
    }

    @Test
    void aTrainThatAlreadyLeftTheStationCannotBeDelayedThere() {
        clock.setNow(DayTime.of(9, 6)); // PLO pleacă la 09:05

        CommandException e = commandError(() -> service.addDelay("IR1621", "PLO", 5, 1L));

        assertEquals(ErrorCode.VALIDATION, e.code());
        assertTrue(e.getMessage().contains("a plecat deja"));
        assertTrue(store.written.isEmpty());
    }

    @Test
    void theBoundaryMomentIsStillValid() {
        clock.setNow(DayTime.of(9, 5)); // exact ora plecării

        DelayOutcome outcome = service.addDelay("IR1621", "PLO", 5, 1L);

        assertEquals(5, outcome.run().stopAt(2).delayMinutes());
    }

    @Test
    void aStationAheadOfTheTrainCanStillBeDelayed() {
        clock.setNow(DayTime.of(9, 30)); // trenul a plecat din BRV și PLO, dar nu a ajuns la BUC

        DelayOutcome outcome = service.addDelay("IR1621", "BUC", 20, 1L);

        assertEquals(20, outcome.run().stopAt(3).delayMinutes());
        assertEquals(ErrorCode.VALIDATION, commandError(() -> service.addDelay("IR1621", "BRV", 5, 1L)).code());
    }

    @Test
    void atTheLastStopTheArrivalIsTheReferenceTime() {
        clock.setNow(DayTime.of(11, 1)); // sosirea în BUC era la 11:00

        assertEquals(ErrorCode.VALIDATION, commandError(() -> service.addDelay("IR1621", "BUC", 5, 1L)).code());
    }

    @Test
    void aDelayedTrainCanBeDelayedUntilItsActualDeparture() {
        service.addDelay("IR1621", "BRV", 30, 1L); // BRV pleacă acum la 08:30
        clock.setNow(DayTime.of(8, 20));

        DelayOutcome outcome = service.addDelay("IR1621", "BRV", 5, 1L);

        assertEquals(35, outcome.run().stopAt(1).delayMinutes());
    }

    @Test
    void dayOverflowChangesNothing() {
        TrainRun before = service.run("R2002").orElseThrow();

        assertThrows(DayOverflowException.class, () -> service.addDelay("R2002", "PLO", 31, 1L));

        assertEquals(before, service.run("R2002").orElseThrow());
        assertTrue(store.written.isEmpty());
    }

    @Test
    void sqlErrorLeavesTheMemoryUnchanged() {
        TrainRun before = service.run("IR1621").orElseThrow();
        store.failWrites = true;

        assertThrows(DatabaseException.class, () -> service.addDelay("IR1621", "PLO", 10, 1L));

        assertEquals(before, service.run("IR1621").orElseThrow());
        assertEquals(0, service.run("IR1621").orElseThrow().stopAt(3).delayMinutes());
    }

    @Test
    void afterAFailedWriteTheNextDelayStillWorks() {
        store.failWrites = true;
        assertThrows(DatabaseException.class, () -> service.addDelay("IR1621", "PLO", 10, 1L));
        store.failWrites = false;

        service.addDelay("IR1621", "PLO", 10, 1L);

        assertEquals(10, service.run("IR1621").orElseThrow().stopAt(3).delayMinutes());
    }

    @Test
    void addDelayBeforeStartIsAnError() {
        SimulationService fresh = new SimulationService(store, clock);

        assertThrows(IllegalStateException.class, () -> fresh.addDelay("IR1621", "PLO", 5, 1L));
    }

    @Test
    void concurrentDelaysAreNotLost() throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(8);
        try {
            List<Future<DelayOutcome>> futures = new ArrayList<>();
            for (int i = 0; i < 20; i++) {
                futures.add(pool.submit(() -> service.addDelay("IR1621", "BRV", 1, 1L)));
            }
            for (Future<DelayOutcome> f : futures) {
                f.get(5, TimeUnit.SECONDS);
            }
        } finally {
            pool.shutdownNow();
        }

        assertEquals(20, service.run("IR1621").orElseThrow().stopAt(3).delayMinutes());
        assertEquals(20, store.written.size());
        assertFalse(store.written.isEmpty());
    }
}