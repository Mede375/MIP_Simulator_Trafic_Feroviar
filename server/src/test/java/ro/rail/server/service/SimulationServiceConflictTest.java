package ro.rail.server.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import ro.rail.common.model.Conflict;
import ro.rail.common.model.DayOverflowException;
import ro.rail.common.model.DayTime;
import ro.rail.common.model.RouteStop;
import ro.rail.common.model.RunStop;
import ro.rail.common.model.Train;
import ro.rail.common.model.TrainRun;
import ro.rail.server.db.DatabaseException;

/** ADD_DELAY cu rezolvarea conflictelor, la nivel de serviciu (fără bază de date). */
class SimulationServiceConflictTest {

    private static final LocalDate DAY = LocalDate.of(2026, 12, 28);
    private static final Map<String, Integer> CAPACITIES = Map.of("O", 50, "S", 1, "D", 50);

    private static final class Store implements RunStore {
        final List<DelayChange> changes = Collections.synchronizedList(new ArrayList<>());
        boolean fail;
        final List<TrainRun> runs;

        Store(List<TrainRun> runs) {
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
        public Map<String, Integer> stationCapacities() {
            return CAPACITIES;
        }

        @Override
        public void applyChange(DelayChange change) {
            if (fail) {
                throw new DatabaseException("SQLITE_BUSY simulat");
            }
            changes.add(change);
        }
    }

    private static int hm(int h, int m) {
        return h * 60 + m;
    }

    private static DayTime t(int minutes) {
        return DayTime.ofMinutes(minutes);
    }

    /** O (plecare) → S (sosire, plecare) → D (sosire). */
    private static TrainRun train(String id, int oDep, int sArr, int sDep, int dArr) {
        return TrainRun.scheduled(new Train(id, null, List.of(
                new RouteStop(1, "O", null, t(oDep)),
                new RouteStop(2, "S", t(sArr), t(sDep)),
                new RouteStop(3, "D", t(dArr), null))), DAY);
    }

    private Store store;
    private SimulationService service;

    @BeforeEach
    void setUp() {
        store = new Store(List.of(
                train("T1", hm(8, 0), hm(9, 0), hm(9, 5), hm(11, 0)),
                train("T2", hm(8, 10), hm(9, 10), hm(9, 15), hm(11, 15)),
                train("T3", hm(22, 30), hm(23, 0), hm(23, 30), hm(23, 40)),
                train("T4", hm(22, 40), hm(23, 35), hm(23, 37), hm(23, 50))));
        service = new SimulationService(store, new ManualSimulationClock(t(hm(7, 0))),
                new DelayPropagator(), new ConflictResolver());
        service.start();
    }

    @Test
    void aManualDelayThatCausesAConflictDelaysTheOtherTrain() {
        DelayOutcome outcome = service.addDelay("T1", "O", 8, 42L); // T1 ajunge în S la 09:08, T2 voia 09:10

        assertEquals(1, outcome.conflicts().size());
        Conflict c = outcome.conflicts().get(0);
        assertEquals("S", c.stationId());
        assertEquals("T2", c.trainId());
        assertEquals(2, c.seq());
        assertEquals(t(hm(9, 10)), c.desiredTime());
        assertEquals(t(hm(9, 13)), c.grantedTime());
        assertEquals(3, c.extraDelayMinutes());
        assertEquals(8, outcome.run().stopAt(3).delayMinutes()); // trenul întârziat manual
        assertEquals(3, service.run("T2").orElseThrow().stopAt(3).delayMinutes()); // trenul afectat
        assertEquals(hm(11, 18), service.run("T2").orElseThrow().stopAt(3).actualArrival().getMinutes());
        assertEquals(hm(9, 10), service.run("T2").orElseThrow().stopAt(2).plannedArrival().getMinutes());
        assertEquals(0, service.run("T3").orElseThrow().stopAt(3).delayMinutes());
    }

    @Test
    void everythingIsHandedToTheStoreInOneAtomicChange() {
        service.addDelay("T1", "O", 8, 42L);

        assertEquals(1, store.changes.size());
        DelayChange change = store.changes.get(0);
        assertEquals(42L, change.userId());
        assertEquals("T1", change.manualEvent().trainId());
        assertEquals(8, change.manualEvent().minutes());
        assertEquals(Set.of("T1", "T2"),
                change.changedRuns().stream().map(r -> r.train().id()).collect(Collectors.toSet()));
        assertEquals(1, change.conflicts().size());
        assertEquals(CAPACITIES, change.capacities());
        assertEquals(service.run("T2").orElseThrow(),
                change.changedRuns().stream().filter(r -> r.train().id().equals("T2")).findFirst().orElseThrow());
    }

    @Test
    void withoutConflictsOnlyTheDelayedTrainIsWritten() {
        DelayOutcome outcome = service.addDelay("T1", "O", 3, 1L); // T1 în S la 09:03–09:08, T2 la 09:10

        assertTrue(outcome.conflicts().isEmpty());
        DelayChange change = store.changes.get(0);
        assertEquals(1, change.changedRuns().size());
        assertEquals("T1", change.changedRuns().get(0).train().id());
        assertTrue(change.conflicts().isEmpty());
    }

    @Test
    void aSecondDelayOnlyReportsTheNewConflict() {
        service.addDelay("T1", "O", 8, 1L);

        DelayOutcome second = service.addDelay("T1", "O", 1, 1L); // T1 în S la 09:09–09:14

        assertEquals(1, second.conflicts().size());
        assertEquals("T2", second.conflicts().get(0).trainId());
        assertEquals(t(hm(9, 13)), second.conflicts().get(0).desiredTime());
        assertEquals(t(hm(9, 14)), second.conflicts().get(0).grantedTime());
        assertEquals(4, service.run("T2").orElseThrow().stopAt(3).delayMinutes());
    }

    @Test
    void sqlErrorLeavesEveryTrainUnchanged() {
        List<TrainRun> before = service.runs();
        store.fail = true;

        assertThrows(DatabaseException.class, () -> service.addDelay("T1", "O", 8, 1L));

        assertEquals(before, service.runs());
    }

    @Test
    void aConflictThatWouldPassMidnightRejectsTheWholeCommand() {
        List<TrainRun> before = service.runs();

        // T3 întârziat cu 15 ocupă S până la 23:45; T4 (voia 23:35) ar primi +10 și ar ajunge în D la 00:00
        assertThrows(DayOverflowException.class, () -> service.addDelay("T3", "O", 15, 1L));

        assertEquals(before, service.runs());
        assertTrue(store.changes.isEmpty());
    }

    @Test
    void capacityIsNeverExceededWhateverTheDelays() {
        int[][] delays = {{0, 8}, {0, 2}, {1, 5}, {0, 4}, {1, 1}};
        String[] trains = {"T1", "T2"};
        for (int[] d : delays) {
            try {
                service.addDelay(trains[d[0]], "O", d[1], 1L);
            } catch (RuntimeException expected) {
                // întârzieri refuzate (tren plecat, depășire) nu strică invariantul
            }
            assertNoOverCapacity(service.runs());
        }
        assertTrue(store.changes.size() >= 3);
    }

    @Test
    void theOutcomeCarriesTheFinalRunOfTheDelayedTrain() {
        // T2 întârziat cu 5 ajunge în S la 09:15–09:20, după ce T1 a plecat (09:05): niciun conflict
        DelayOutcome outcome = service.addDelay("T2", "O", 5, 1L);

        assertTrue(outcome.conflicts().isEmpty());
        assertEquals(5, outcome.run().stopAt(3).delayMinutes());
        assertEquals(outcome.run(), service.run("T2").orElseThrow());
    }

    private static void assertNoOverCapacity(List<TrainRun> runs) {
        int[] counts = new int[DayTime.MINUTES_PER_DAY + 2];
        for (TrainRun run : runs) {
            for (RunStop stop : run.stops()) {
                if (!stop.stationId().equals("S")) {
                    continue;
                }
                int start = stop.actualArrival().getMinutes();
                int end = Math.max(stop.actualDeparture().getMinutes(), start + 1);
                for (int minute = start; minute < end; minute++) {
                    counts[minute]++;
                    assertTrue(counts[minute] <= CAPACITIES.get("S"), "gara S depășește capacitatea la " + minute);
                }
            }
        }
    }
}