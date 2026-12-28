package ro.rail.server.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import ro.rail.common.model.DayTime;
import ro.rail.common.model.RouteStop;
import ro.rail.common.model.Station;
import ro.rail.common.model.Train;
import ro.rail.common.model.TrainRun;
import ro.rail.common.protocol.ErrorCode;
import ro.rail.server.auth.InMemoryUserDao;
import ro.rail.server.command.CommandException;

/** Trenuri și trasee: validarea traseului și întreținerea circulației zilei curente. */
class NetworkServiceTrainTest {

    private static final LocalDate TODAY = LocalDate.of(2026, 11, 16);

    private InMemoryStationDao stationDao;
    private InMemoryTrainDao trainDao;
    private InMemoryTrainRunDao runDao;
    private AtomicInteger refreshes;
    private NetworkService network;

    private static RouteStop stop(int seq, String station, DayTime arrival, DayTime departure) {
        return new RouteStop(seq, station, arrival, departure);
    }

    private static List<RouteStop> route(String... stations) {
        // BRV 08:00 -> ... -> ultima, câte 1h între opriri
        java.util.ArrayList<RouteStop> stops = new java.util.ArrayList<>();
        for (int i = 0; i < stations.length; i++) {
            DayTime arrival = i == 0 ? null : DayTime.of(8 + i, 0);
            DayTime departure = i == stations.length - 1 ? null : DayTime.of(8 + i, 5);
            stops.add(stop(i + 1, stations[i], arrival, departure));
        }
        return stops;
    }

    @BeforeEach
    void setUp() {
        stationDao = new InMemoryStationDao();
        trainDao = new InMemoryTrainDao();
        runDao = new InMemoryTrainRunDao();
        refreshes = new AtomicInteger();
        stationDao.insert(new Station("BRV", "Brașov", 4));
        stationDao.insert(new Station("PLO", "Ploiești", 2));
        stationDao.insert(new Station("BUC", "București Nord", 8));
        stationDao.insert(new Station("CLJ", "Cluj-Napoca", 6));
        network = new NetworkService(InMemoryUserDao.transactor(), stationDao, trainDao, runDao,
                () -> Optional.of(TODAY), refreshes::incrementAndGet);
    }

    private CommandException validation(Runnable action) {
        CommandException e = assertThrows(CommandException.class, action::run);
        assertEquals(ErrorCode.VALIDATION, e.code());
        return e;
    }

    // ---- create ------------------------------------------------------------------------------

    @Test
    void createdTrainIsStoredWithItsRouteAndGetsTodaysRun() {
        Train train = network.createTrain("IR1621", "InterRegio", route("BRV", "PLO", "BUC"));

        assertEquals(train, trainDao.findById("IR1621").orElseThrow());
        assertEquals(3, train.stops().size());
        TrainRun run = runDao.findByTrainAndDate("IR1621", TODAY).orElseThrow();
        assertEquals(0, run.stops().get(2).delayMinutes());
        assertEquals(1, refreshes.get());
        assertEquals(train, network.getTrain("IR1621"));
        assertEquals(List.of(train), network.listTrains());
    }

    @Test
    void anInvalidRouteIsRejectedWithoutAnyChange() {
        // sub 2 opriri
        assertThrows(IllegalArgumentException.class, () -> network.createTrain("T1", null, route("BRV")));
        // sosire înaintea plecării anterioare
        List<RouteStop> backwards = List.of(
                stop(1, "BRV", null, DayTime.of(10, 0)),
                stop(2, "BUC", DayTime.of(9, 0), null));
        assertThrows(IllegalArgumentException.class, () -> network.createTrain("T1", null, backwards));
        // seq care nu merge 1..n
        List<RouteStop> badSeq = List.of(
                stop(1, "BRV", null, DayTime.of(8, 0)),
                stop(3, "BUC", DayTime.of(9, 0), null));
        assertThrows(IllegalArgumentException.class, () -> network.createTrain("T1", null, badSeq));

        assertTrue(trainDao.findAll().isEmpty());
        assertTrue(runDao.findByDate(TODAY).isEmpty());
        assertEquals(0, refreshes.get());
    }

    @Test
    void unknownStationsAreNamedInTheError() {
        CommandException e = validation(() -> network.createTrain("T1", null, route("BRV", "XXX", "YYY")));

        assertTrue(e.getMessage().contains("XXX") && e.getMessage().contains("YYY"));
        assertTrue(trainDao.findAll().isEmpty());
    }

    @Test
    void aStationCannotAppearTwiceInARoute() {
        validation(() -> network.createTrain("T1", null, route("BRV", "BUC", "BRV")));

        assertTrue(trainDao.findAll().isEmpty());
    }

    @Test
    void aDuplicateTrainIdIsRejected() {
        network.createTrain("IR1621", null, route("BRV", "BUC"));

        validation(() -> network.createTrain("IR1621", null, route("BRV", "CLJ")));

        assertEquals(1, trainDao.findAll().size());
        assertEquals(1, refreshes.get());
    }

    @Test
    void withoutADailyRunSourceOnlyTheTrainIsStored() {
        NetworkService plain = new NetworkService(InMemoryUserDao.transactor(), stationDao, trainDao);

        plain.createTrain("T1", null, route("BRV", "BUC"));

        assertEquals(1, trainDao.findAll().size());
        assertTrue(runDao.findByDate(TODAY).isEmpty());
    }

    // ---- update ------------------------------------------------------------------------------

    @Test
    void changingTheRouteRebuildsTodaysRunFromTheNewTimetable() {
        Train before = network.createTrain("IR1621", "InterRegio", route("BRV", "PLO", "BUC"));
        long oldRunId = runDao.findRunId("IR1621", TODAY).orElseThrow();
        // o întârziere acumulată pe orarul vechi
        TrainRun delayed = new DelayPropagator().propagate(runDao.findById(oldRunId).orElseThrow(), 1, 20);
        runDao.updateStops(oldRunId, delayed);
        assertEquals(20, runDao.findById(oldRunId).orElseThrow().stops().get(2).delayMinutes());

        Train after = network.updateTrain("IR1621", null, route("BRV", "CLJ"));

        assertEquals(2, after.stops().size());
        assertEquals("InterRegio", after.name());
        assertEquals(after, trainDao.findById("IR1621").orElseThrow());
        TrainRun run = runDao.findByTrainAndDate("IR1621", TODAY).orElseThrow();
        assertEquals(2, run.stops().size());
        assertEquals("CLJ", run.stops().get(1).stationId());
        assertEquals(0, run.stops().get(1).delayMinutes());
        assertEquals(1, runDao.findByDate(TODAY).size());
        assertEquals(2, refreshes.get());
        assertEquals(3, before.stops().size());
    }

    @Test
    void renamingOnlyKeepsTheRunAndItsDelays() {
        network.createTrain("IR1621", "InterRegio", route("BRV", "PLO", "BUC"));
        long runId = runDao.findRunId("IR1621", TODAY).orElseThrow();
        runDao.updateStops(runId, new DelayPropagator().propagate(runDao.findById(runId).orElseThrow(), 1, 15));

        Train renamed = network.updateTrain("IR1621", "Rapid", null);

        assertEquals("Rapid", renamed.name());
        assertEquals(route("BRV", "PLO", "BUC"), renamed.stops());
        assertEquals(runId, runDao.findRunId("IR1621", TODAY).orElseThrow());
        assertEquals(15, runDao.findById(runId).orElseThrow().stops().get(2).delayMinutes());
    }

    @Test
    void updateValidatesTheNewRouteAndLeavesEverythingAsItWas() {
        Train original = network.createTrain("IR1621", null, route("BRV", "PLO", "BUC"));

        validation(() -> network.updateTrain("IR1621", null, route("BRV", "XXX")));
        validation(() -> network.updateTrain("IR1621", null, route("BRV", "BUC", "BRV")));
        assertThrows(IllegalArgumentException.class, () -> network.updateTrain("IR1621", null, route("BRV")));
        validation(() -> network.updateTrain("IR1621", null, null)); // nimic de schimbat

        assertEquals(original, trainDao.findById("IR1621").orElseThrow());
        assertEquals(3, runDao.findByTrainAndDate("IR1621", TODAY).orElseThrow().stops().size());
        assertEquals(1, refreshes.get());
    }

    @Test
    void updatingAnUnknownTrainIsNotFound() {
        assertEquals(ErrorCode.NOT_FOUND, assertThrows(CommandException.class,
                () -> network.updateTrain("NU", "x", null)).code());
    }

    // ---- delete ------------------------------------------------------------------------------

    @Test
    void deletingATrainRemovesItAndFreesItsStations() {
        network.createTrain("IR1621", null, route("BRV", "BUC"));
        // gara e încă folosită
        validation(() -> network.deleteStation("BRV"));

        network.deleteTrain("IR1621");

        assertTrue(trainDao.findById("IR1621").isEmpty());
        assertEquals(2, refreshes.get());
        network.deleteStation("BRV");
        assertTrue(stationDao.findById("BRV").isEmpty());
    }

    @Test
    void deletingAnUnknownTrainIsNotFoundAndDoesNotRefresh() {
        assertEquals(ErrorCode.NOT_FOUND, assertThrows(CommandException.class,
                () -> network.deleteTrain("NU")).code());
        assertEquals(0, refreshes.get());
    }
}