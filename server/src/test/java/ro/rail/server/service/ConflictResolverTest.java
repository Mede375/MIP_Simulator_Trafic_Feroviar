package ro.rail.server.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import org.junit.jupiter.api.Test;
import ro.rail.common.model.Conflict;
import ro.rail.common.model.DayOverflowException;
import ro.rail.common.model.DayTime;
import ro.rail.common.model.RouteStop;
import ro.rail.common.model.RunStop;
import ro.rail.common.model.Train;
import ro.rail.common.model.TrainRun;
import ro.rail.server.service.ConflictResolver.Resolution;

/**
 * ConflictResolver, conform docs/ocupare-linii-si-prioritate.md. Trenurile de test au traseul
 * O (plecare cu 30 de minute înainte) → S (sosire la ora dorită, staționare) → D (30 de minute după plecarea
 * din S); gările O și D au capacitate mare, deci conflictele apar doar în S.
 */
class ConflictResolverTest {

    private static final LocalDate DAY = LocalDate.of(2026, 12, 28);
    private static final DelayPropagator PROPAGATOR = new DelayPropagator();
    private final ConflictResolver resolver = new ConflictResolver();

    private static int hm(int h, int m) {
        return h * 60 + m;
    }

    private static DayTime t(int minutes) {
        return DayTime.ofMinutes(minutes);
    }

    private static Map<String, Integer> caps(int sLines) {
        return Map.of("O", 50, "S", sLines, "D", 50);
    }

    /** Tren O→S→D cu sosirea planificată în S la {@code plannedArr}, întârziat cu {@code delay} minute. */
    private static TrainRun run(String id, int plannedArr, int dwell, int delay) {
        Train train = new Train(id, null, List.of(
                new RouteStop(1, "O", null, t(plannedArr - 30)),
                new RouteStop(2, "S", t(plannedArr), t(plannedArr + dwell)),
                new RouteStop(3, "D", t(plannedArr + dwell + 30), null)));
        TrainRun scheduled = TrainRun.scheduled(train, DAY);
        return delay == 0 ? scheduled : PROPAGATOR.propagate(scheduled, 1, delay);
    }

    private static TrainRun run(String id, int arr, int dwell) {
        return run(id, arr, dwell, 0);
    }

    private static int arrivalAtS(Resolution r, String trainId) {
        return r.runs().stream().filter(x -> x.train().id().equals(trainId)).findFirst().orElseThrow()
                .stopAt(2).actualArrival().getMinutes();
    }

    private static TrainRun runOf(Resolution r, String trainId) {
        return r.runs().stream().filter(x -> x.train().id().equals(trainId)).findFirst().orElseThrow();
    }

    // ---- fără conflict -----------------------------------------------------------------------

    @Test
    void noRunsMeansNoConflicts() {
        Resolution r = resolver.resolve(List.of(), caps(1));

        assertTrue(r.runs().isEmpty());
        assertTrue(r.conflicts().isEmpty());
    }

    @Test
    void trainsThatFitTogetherAreUntouched() {
        List<TrainRun> runs = List.of(run("A", hm(10, 0), 5), run("B", hm(10, 3), 5));

        Resolution r = resolver.resolve(runs, caps(2));

        assertTrue(r.conflicts().isEmpty());
        assertEquals(runs, r.runs());
    }

    @Test
    void exampleA_arrivingWhenTheOtherDepartsIsNotAConflict() {
        Resolution r = resolver.resolve(List.of(run("A", hm(10, 0), 5), run("B", hm(10, 5), 5)), caps(1));

        assertTrue(r.conflicts().isEmpty());
    }

    // ---- exemple din document ----------------------------------------------------------------

    @Test
    void exampleB_simpleConflictDelaysTheLaterTrain() {
        TrainRun a = run("A", hm(10, 0), 5);
        TrainRun b = run("B", hm(10, 3), 5);

        Resolution r = resolver.resolve(List.of(a, b), caps(1));

        assertEquals(1, r.conflicts().size());
        Conflict c = r.conflicts().get(0);
        assertEquals("S", c.stationId());
        assertEquals("B", c.trainId());
        assertEquals(DAY, c.date());
        assertEquals(2, c.seq());
        assertEquals(t(hm(10, 3)), c.desiredTime());
        assertEquals(t(hm(10, 5)), c.grantedTime());
        assertEquals(2, c.extraDelayMinutes());
        assertEquals(a, runOf(r, "A"));
        assertEquals(hm(10, 5), arrivalAtS(r, "B"));
    }

    @Test
    void exampleC_theMoreDelayedTrainWinsAtTheSameMinute() {
        TrainRun onTime = run("A", hm(10, 0), 5, 0);
        TrainRun late = run("B", hm(9, 48), 5, 12); // sosește tot la 10:00, cu 12 minute întârziere

        Resolution r = resolver.resolve(List.of(onTime, late), caps(1));

        assertEquals(1, r.conflicts().size());
        assertEquals("A", r.conflicts().get(0).trainId());
        assertEquals(5, r.conflicts().get(0).extraDelayMinutes());
        assertEquals(hm(10, 0), arrivalAtS(r, "B"));
        assertEquals(hm(10, 5), arrivalAtS(r, "A"));
    }

    @Test
    void exampleD_fullTieIsBrokenByTrainId() {
        Resolution r = resolver.resolve(List.of(run("R2002", hm(10, 0), 5), run("IR1621", hm(10, 0), 5)), caps(1));

        assertEquals(1, r.conflicts().size());
        assertEquals("R2002", r.conflicts().get(0).trainId());
        assertEquals(hm(10, 0), arrivalAtS(r, "IR1621"));
        assertEquals(hm(10, 5), arrivalAtS(r, "R2002"));
    }

    @Test
    void exampleE_withTwoLinesOnlyTheThirdTrainWaits() {
        Resolution r = resolver.resolve(
                List.of(run("C", hm(10, 0), 5), run("A", hm(10, 0), 5), run("B", hm(10, 0), 5)), caps(2));

        assertEquals(1, r.conflicts().size());
        assertEquals("C", r.conflicts().get(0).trainId());
        assertEquals(5, r.conflicts().get(0).extraDelayMinutes());
    }

    @Test
    void exampleF_aSlotGrantedAfterAConflictIsGuaranteedToThatTrain() {
        TrainRun a = run("A", hm(10, 0), 5);
        TrainRun c = run("C", hm(10, 1), 5);
        TrainRun b = run("B", hm(10, 3), 5);

        Resolution r = resolver.resolve(List.of(a, b, c), caps(1));

        assertEquals(2, r.conflicts().size());
        Conflict first = r.conflicts().get(0); // C e procesat înaintea lui B (10:01 < 10:03)
        assertEquals("C", first.trainId());
        assertEquals(4, first.extraDelayMinutes()); // 10:01 → 10:05
        Conflict second = r.conflicts().get(1);
        assertEquals("B", second.trainId());
        assertEquals(t(hm(10, 3)), second.desiredTime());
        assertEquals(t(hm(10, 10)), second.grantedTime()); // nu 10:05: locul acela e rezervat lui C
        assertEquals(7, second.extraDelayMinutes());
        assertEquals(a, runOf(r, "A"));
    }

    @Test
    void exampleG_aConflictThatPushesPastMidnightIsRejected() {
        TrainRun a = TrainRun.scheduled(new Train("A", null, List.of(
                new RouteStop(1, "O", null, t(hm(22, 30))),
                new RouteStop(2, "S", t(hm(23, 0)), t(hm(23, 58))),
                new RouteStop(3, "D", t(hm(23, 59)), null))), DAY);
        TrainRun b = TrainRun.scheduled(new Train("B", null, List.of(
                new RouteStop(1, "O", null, t(hm(23, 0))),
                new RouteStop(2, "S", t(hm(23, 30)), t(hm(23, 35))),
                new RouteStop(3, "D", t(hm(23, 59)), null))), DAY);

        assertThrows(DayOverflowException.class, () -> resolver.resolve(List.of(a, b), caps(1)));
    }

    @Test
    void exampleH_theExtraDelayShiftsTheStopAndTheFollowingOnesOnly() {
        Train train = new Train("B", null, List.of(
                new RouteStop(1, "O", null, t(hm(9, 0))),
                new RouteStop(2, "S", t(hm(10, 3)), t(hm(10, 8))),
                new RouteStop(3, "D", t(hm(10, 30)), t(hm(10, 32))),
                new RouteStop(4, "E", t(hm(11, 0)), null)));
        Map<String, Integer> capacities = Map.of("O", 50, "S", 1, "D", 50, "E", 50);

        Resolution r = resolver.resolve(List.of(run("A", hm(10, 0), 5), TrainRun.scheduled(train, DAY)), capacities);

        TrainRun b = runOf(r, "B");
        assertEquals(hm(9, 0), b.stopAt(1).actualDeparture().getMinutes());
        assertEquals(hm(10, 5), b.stopAt(2).actualArrival().getMinutes());
        assertEquals(hm(10, 10), b.stopAt(2).actualDeparture().getMinutes());
        assertEquals(hm(10, 32), b.stopAt(3).actualArrival().getMinutes());
        assertEquals(hm(11, 2), b.stopAt(4).actualArrival().getMinutes());
        assertEquals(2, b.stopAt(4).delayMinutes());
        assertEquals(hm(10, 3), b.stopAt(2).plannedArrival().getMinutes()); // planul nu se schimbă
    }

    // ---- alte cazuri -------------------------------------------------------------------------

    @Test
    void aConflictCanCascadeToTheNextStation() {
        // A ține S până la 10:10, deci B (10:05) primește +5; cu ora nouă ajunge în D (10:35) când C e acolo
        Train a = new Train("A", null, List.of(
                new RouteStop(1, "O", null, t(hm(9, 30))),
                new RouteStop(2, "S", t(hm(10, 0)), t(hm(10, 10))),
                new RouteStop(3, "E", t(hm(11, 0)), null)));
        Train b = new Train("B", null, List.of(
                new RouteStop(1, "O", null, t(hm(9, 40))),
                new RouteStop(2, "S", t(hm(10, 5)), t(hm(10, 6))),
                new RouteStop(3, "D", t(hm(10, 30)), t(hm(10, 40))),
                new RouteStop(4, "E", t(hm(11, 30)), null)));
        Train c = new Train("C", null, List.of(
                new RouteStop(1, "O", null, t(hm(9, 50))),
                new RouteStop(2, "D", t(hm(10, 32)), t(hm(10, 38))),
                new RouteStop(3, "E", t(hm(12, 0)), null)));
        Map<String, Integer> capacities = Map.of("O", 50, "S", 1, "D", 1, "E", 50);

        Resolution r = resolver.resolve(
                List.of(TrainRun.scheduled(a, DAY), TrainRun.scheduled(b, DAY), TrainRun.scheduled(c, DAY)),
                capacities);

        assertEquals(2, r.conflicts().size());
        Conflict inS = r.conflicts().get(0);
        assertEquals("S", inS.stationId());
        assertEquals("B", inS.trainId());
        assertEquals(5, inS.extraDelayMinutes()); // 10:05 → 10:10
        Conflict inD = r.conflicts().get(1);
        assertEquals("D", inD.stationId());
        assertEquals("B", inD.trainId());
        assertEquals(t(hm(10, 35)), inD.desiredTime()); // 10:30 planificat + 5 din conflictul anterior
        assertEquals(t(hm(10, 38)), inD.grantedTime()); // C pleacă la 10:38
        TrainRun resolvedB = runOf(r, "B");
        assertEquals(hm(10, 38), resolvedB.stopAt(3).actualArrival().getMinutes());
        assertEquals(hm(11, 38), resolvedB.stopAt(4).actualArrival().getMinutes());
        assertEquals(8, resolvedB.stopAt(4).delayMinutes()); // întârzierile din cele două conflicte se adună
        assertEquals(hm(10, 32), runOf(r, "C").stopAt(2).actualArrival().getMinutes()); // C nu e atins
        assertNoOverCapacity(r.runs(), capacities);
    }

    @Test
    void aTrainCanBeDelayedAtItsFirstStop() {
        Map<String, Integer> capacities = Map.of("O", 1, "S", 5, "D", 50);
        TrainRun a = run("A", hm(10, 0), 5); // pleacă din O la 09:30
        TrainRun b = run("B", hm(10, 0), 5); // tot la 09:30 → una așteaptă

        Resolution r = resolver.resolve(List.of(a, b), capacities);

        assertEquals(1, r.conflicts().size());
        Conflict c = r.conflicts().get(0);
        assertEquals("O", c.stationId());
        assertEquals("B", c.trainId());
        assertEquals(1, c.seq());
        assertEquals(1, c.extraDelayMinutes()); // ocuparea la capete durează un minut
        assertEquals(hm(10, 1), arrivalAtS(r, "B"));
    }

    @Test
    void theInputRunsAreNotModifiedAndTheResultKeepsTheirOrder() {
        TrainRun a = run("A", hm(10, 0), 5);
        TrainRun b = run("B", hm(10, 3), 5);
        List<TrainRun> input = new ArrayList<>(List.of(b, a));
        List<TrainRun> copy = List.copyOf(input);

        Resolution r = resolver.resolve(input, caps(1));

        assertEquals(copy, input);
        assertEquals("B", r.runs().get(0).train().id());
        assertEquals("A", r.runs().get(1).train().id());
    }

    @Test
    void resolutionListsAreUnmodifiable() {
        Resolution r = resolver.resolve(List.of(run("A", hm(10, 0), 5)), caps(1));

        assertThrows(UnsupportedOperationException.class, () -> r.runs().clear());
        assertThrows(UnsupportedOperationException.class, () -> r.conflicts().clear());
    }

    @Test
    void theResultDoesNotDependOnTheOrderOfTheInput() {
        List<TrainRun> runs = new ArrayList<>();
        runs.add(run("T1", hm(10, 0), 5));
        runs.add(run("T2", hm(10, 0), 7));
        runs.add(run("T3", hm(10, 2), 5, 0));
        runs.add(run("T4", hm(9, 50), 5, 12));
        runs.add(run("T5", hm(10, 4), 3));
        runs.add(run("T6", hm(10, 4), 9));
        Resolution reference = resolver.resolve(runs, caps(2));
        Map<String, TrainRun> expectedRuns = byId(reference.runs());

        Random random = new Random(7);
        for (int i = 0; i < 50; i++) {
            List<TrainRun> shuffled = new ArrayList<>(runs);
            Collections.shuffle(shuffled, random);
            Resolution other = resolver.resolve(shuffled, caps(2));

            assertEquals(reference.conflicts(), other.conflicts());
            assertEquals(expectedRuns, byId(other.runs()));
        }
    }

    @Test
    void resolvingAnAlreadyResolvedStateFindsNothingNew() {
        List<TrainRun> runs = List.of(run("A", hm(10, 0), 5), run("B", hm(10, 1), 5), run("C", hm(10, 2), 5),
                run("D", hm(10, 2), 6), run("E", hm(9, 45), 5, 16));
        Resolution first = resolver.resolve(runs, caps(2));
        assertTrue(first.conflicts().size() >= 2);

        Resolution second = resolver.resolve(first.runs(), caps(2));

        assertTrue(second.conflicts().isEmpty());
        assertEquals(first.runs(), second.runs());
    }

    @Test
    void capacityIsNeverExceededAndRecalculationAlwaysEnds() {
        Map<String, Integer> capacities = Map.of("A", 1, "B", 2, "C", 1, "D", 3);
        String[] stations = {"A", "B", "C", "D"};
        Random random = new Random(2026);
        for (int round = 0; round < 25; round++) {
            List<TrainRun> runs = new ArrayList<>();
            for (int i = 0; i < 30; i++) {
                int start = hm(5, 0) + random.nextInt(300);
                List<RouteStop> stops = new ArrayList<>();
                int time = start;
                int count = 3 + random.nextInt(3);
                for (int s = 1; s <= count; s++) {
                    String station = stations[random.nextInt(stations.length)];
                    if (s == 1) {
                        stops.add(new RouteStop(s, station, null, t(time)));
                    } else if (s == count) {
                        time += 10 + random.nextInt(30);
                        stops.add(new RouteStop(s, station, t(time), null));
                    } else {
                        time += 10 + random.nextInt(30);
                        int dep = time + random.nextInt(8);
                        stops.add(new RouteStop(s, station, t(time), t(dep)));
                        time = dep;
                    }
                }
                runs.add(TrainRun.scheduled(new Train("T" + String.format("%02d", i), null, stops), DAY));
            }

            Resolution r = resolver.resolve(runs, capacities);

            assertNoOverCapacity(r.runs(), capacities);
            for (TrainRun resolved : r.runs()) { // întârzierile nu scad
                for (RunStop stop : resolved.stops()) {
                    assertTrue(stop.delayMinutes() >= 0);
                }
            }
            assertTrue(resolver.resolve(r.runs(), capacities).conflicts().isEmpty());
        }
    }

    // ---- date invalide -----------------------------------------------------------------------

    @Test
    void runsFromDifferentDaysAreRejected() {
        TrainRun other = TrainRun.scheduled(run("B", hm(10, 0), 5).train(), DAY.plusDays(1));

        assertThrows(IllegalArgumentException.class,
                () -> resolver.resolve(List.of(run("A", hm(10, 0), 5), other), caps(1)));
    }

    @Test
    void theSameTrainTwiceIsRejected() {
        assertThrows(IllegalArgumentException.class,
                () -> resolver.resolve(List.of(run("A", hm(10, 0), 5), run("A", hm(11, 0), 5)), caps(1)));
    }

    @Test
    void aStationWithoutCapacityIsRejected() {
        assertThrows(IllegalArgumentException.class,
                () -> resolver.resolve(List.of(run("A", hm(10, 0), 5)), Map.of("O", 5, "S", 1)));
    }

    @Test
    void aCapacityBelowOneIsRejected() {
        assertThrows(IllegalArgumentException.class,
                () -> resolver.resolve(List.of(run("A", hm(10, 0), 5)), caps(0)));
    }

    @Test
    void nullArgumentsAreRejected() {
        assertThrows(NullPointerException.class, () -> resolver.resolve(null, caps(1)));
        assertThrows(NullPointerException.class, () -> resolver.resolve(List.of(), null));
    }

    // ---- ajutoare ----------------------------------------------------------------------------

    private static Map<String, TrainRun> byId(List<TrainRun> runs) {
        Map<String, TrainRun> map = new HashMap<>();
        for (TrainRun r : runs) {
            map.put(r.train().id(), r);
        }
        return map;
    }

    /** Verificare independentă de StationOccupancy: la fiecare minut, nr. de trenuri prezente ≤ linii. */
    private static void assertNoOverCapacity(List<TrainRun> runs, Map<String, Integer> capacities) {
        Map<String, int[]> present = new HashMap<>();
        for (TrainRun run : runs) {
            for (RunStop stop : run.stops()) {
                int start = stop.actualArrival() != null
                        ? stop.actualArrival().getMinutes() : stop.actualDeparture().getMinutes();
                int end = stop.actualArrival() != null && stop.actualDeparture() != null
                        ? Math.max(stop.actualDeparture().getMinutes(), start + 1) : start + 1;
                int[] counts = present.computeIfAbsent(stop.stationId(), k -> new int[DayTime.MINUTES_PER_DAY + 2]);
                for (int minute = start; minute < end; minute++) {
                    counts[minute]++;
                }
            }
        }
        for (Map.Entry<String, int[]> e : present.entrySet()) {
            for (int minute = 0; minute < e.getValue().length; minute++) {
                assertTrue(e.getValue()[minute] <= capacities.get(e.getKey()),
                        "gara " + e.getKey() + " depășește capacitatea la minutul " + minute);
            }
        }
    }
}