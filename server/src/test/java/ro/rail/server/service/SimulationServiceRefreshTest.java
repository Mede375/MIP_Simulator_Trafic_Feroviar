package ro.rail.server.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import ro.rail.common.model.Conflict;
import ro.rail.common.model.DayTime;
import ro.rail.common.model.DelayEvent;
import ro.rail.common.model.RouteStop;
import ro.rail.common.model.Train;
import ro.rail.common.model.TrainRun;
import ro.rail.server.db.DatabaseException;

/** Reverificarea conflictelor după o schimbare a rețelei: SimulationService.refreshAfterChange(). */
class SimulationServiceRefreshTest {

    private static final LocalDate DAY = LocalDate.of(2026, 12, 28);

    private static final class Store implements RunStore {
        List<TrainRun> runs = new ArrayList<>();
        final Map<String, Integer> capacities = new HashMap<>();
        final List<List<TrainRun>> appliedRuns = new ArrayList<>();
        final List<List<Conflict>> appliedConflicts = new ArrayList<>();
        int loads;
        boolean fail;

        @Override
        public DaySnapshot loadCurrentDay() {
            loads++;
            return new DaySnapshot(DAY, runs);
        }

        @Override
        public DaySnapshot advanceDay() {
            throw new UnsupportedOperationException();
        }

        @Override
        public void applyDelay(TrainRun updated, DelayEvent event, long userId) {
            throw new UnsupportedOperationException();
        }

        @Override
        public Map<String, Integer> stationCapacities() {
            return capacities;
        }

        @Override
        public void applyConflicts(List<TrainRun> changedRuns, List<Conflict> conflicts,
                                   Map<String, Integer> caps) {
            if (fail) {
                throw new DatabaseException("SQLITE_BUSY simulat");
            }
            appliedRuns.add(changedRuns);
            appliedConflicts.add(conflicts);
        }
    }

    /** Tren cu două opriri: pleacă din {@code origin} la 22:00 și ajunge în {@code dest} la {@code arrival}. */
    private static TrainRun run(String id, String origin, String dest, DayTime arrival, DayTime departure,
                                DayTime nextArrival) {
        List<RouteStop> stops = new ArrayList<>();
        stops.add(new RouteStop(1, origin, null, DayTime.of(22, 0)));
        if (departure == null) {
            stops.add(new RouteStop(2, dest, arrival, null));
        } else {
            stops.add(new RouteStop(2, dest, arrival, departure));
            stops.add(new RouteStop(3, "END", nextArrival, null));
        }
        return TrainRun.scheduled(new Train(id, null, stops), DAY);
    }

    private Store store;

    @BeforeEach
    void setUp() {
        store = new Store();
        store.capacities.put("X", 1);
        store.capacities.put("S1", 1);
        store.capacities.put("S2", 1);
        store.capacities.put("END", 1);
    }

    private SimulationService simulation() {
        return new SimulationService(store, new ManualSimulationClock(DayTime.of(7, 0)), new DelayPropagator(),
                new ConflictResolver());
    }

    @Test
    void plannedOverlapAfterANetworkChangeIsResolvedAndPersisted() {
        store.runs = List.of(
                run("A", "S1", "X", DayTime.of(23, 0), null, null),
                run("B", "S2", "X", DayTime.of(23, 0), null, null));
        SimulationService simulation = simulation();

        List<Conflict> found = simulation.refreshAfterChange();

        assertEquals(1, found.size());
        assertEquals("B", found.get(0).trainId()); // A sosește la fel de devreme, dar are id mai mic
        assertEquals("X", found.get(0).stationId());
        assertEquals(1, store.appliedConflicts.size());
        assertEquals(1, store.appliedRuns.get(0).size());
        assertEquals("B", store.appliedRuns.get(0).get(0).train().id());
        assertTrue(simulation.run("B").orElseThrow().stops().get(1).delayMinutes() > 0);
        assertEquals(0, simulation.run("A").orElseThrow().stops().get(1).delayMinutes());
    }

    @Test
    void aDayWithoutConflictsWritesNothing() {
        store.runs = List.of(
                run("A", "S1", "X", DayTime.of(22, 30), null, null),
                run("B", "S2", "X", DayTime.of(23, 30), null, null));
        SimulationService simulation = simulation();

        assertTrue(simulation.refreshAfterChange().isEmpty());

        assertTrue(store.appliedConflicts.isEmpty());
        assertEquals(2, simulation.runs().size());
    }

    @Test
    void theDayIsReloadedFromTheStoreEveryTime() {
        store.runs = List.of(run("A", "S1", "X", DayTime.of(22, 30), null, null));
        SimulationService simulation = simulation();
        simulation.refreshAfterChange();
        assertEquals(1, simulation.runs().size());

        store.runs = List.of(run("A", "S1", "X", DayTime.of(22, 30), null, null),
                run("C", "S2", "X", DayTime.of(23, 30), null, null));
        simulation.refreshAfterChange();

        assertEquals(2, simulation.runs().size());
        assertEquals(2, store.loads);
    }

    @Test
    void withoutAConflictResolverItOnlyReloads() {
        store.runs = List.of(
                run("A", "S1", "X", DayTime.of(23, 0), null, null),
                run("B", "S2", "X", DayTime.of(23, 0), null, null));
        SimulationService plain = new SimulationService(store, new ManualSimulationClock(DayTime.of(7, 0)));

        assertTrue(plain.refreshAfterChange().isEmpty());

        assertEquals(2, plain.runs().size());
        assertTrue(store.appliedConflicts.isEmpty());
    }

    @Test
    void aDatabaseErrorKeepsTheMemoryEqualToTheDatabase() {
        store.runs = List.of(
                run("A", "S1", "X", DayTime.of(23, 0), null, null),
                run("B", "S2", "X", DayTime.of(23, 0), null, null));
        store.fail = true;
        SimulationService simulation = simulation();

        assertThrows(DatabaseException.class, simulation::refreshAfterChange);

        assertEquals(0, simulation.run("B").orElseThrow().stops().get(1).delayMinutes()); // neschimbat, ca în baza de date
        assertTrue(store.appliedConflicts.isEmpty());
    }

    @Test
    void aResolutionThatWouldPassMidnightIsLoggedNotThrown() {
        // B așteaptă locul lui A și ar pleca la 24:00: rezolvarea depășește ziua
        store.runs = List.of(
                run("A", "S1", "X", DayTime.of(23, 0), null, null),
                run("B", "S2", "X", DayTime.of(23, 0), DayTime.of(23, 58), DayTime.of(23, 59)));
        SimulationService simulation = simulation();

        List<Conflict> found = simulation.refreshAfterChange();

        assertTrue(found.isEmpty());
        assertTrue(store.appliedConflicts.isEmpty());
        assertEquals(2, simulation.runs().size()); // ziua e încărcată, fără modificări
        assertEquals(0, simulation.run("B").orElseThrow().stops().get(1).delayMinutes());
    }
}