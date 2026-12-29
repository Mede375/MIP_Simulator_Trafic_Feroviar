package ro.rail.server.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import ro.rail.common.model.DayTime;
import ro.rail.common.model.RouteStop;
import ro.rail.common.model.Station;
import ro.rail.common.model.Train;
import ro.rail.common.protocol.ErrorCode;
import ro.rail.server.auth.InMemoryUserDao;
import ro.rail.server.command.CommandException;

/**
 * T28: un tren sau o gară cu întârzieri active în ziua curentă nu se modifică (SIMULATION_ACTIVE), iar
 * după o modificare permisă se declanșează reverificarea conflictelor ({@code afterChange}).
 */
class NetworkServiceProtectionTest {

    private static final LocalDate TODAY = LocalDate.of(2026, 11, 16);

    private InMemoryStationDao stationDao;
    private InMemoryTrainDao trainDao;
    private InMemoryTrainRunDao runDao;
    private AtomicInteger refreshes;
    private NetworkService network;

    private static List<RouteStop> route(String... stations) {
        List<RouteStop> stops = new ArrayList<>();
        for (int i = 0; i < stations.length; i++) {
            DayTime arrival = i == 0 ? null : DayTime.of(8 + i, 0);
            DayTime departure = i == stations.length - 1 ? null : DayTime.of(8 + i, 5);
            stops.add(new RouteStop(i + 1, stations[i], arrival, departure));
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

    /** Pune o întârziere pe circulația de azi a trenului (ca după ADD_DELAY). */
    private void delay(String trainId, int seq, int minutes) {
        long runId = runDao.findRunId(trainId, TODAY).orElseThrow();
        runDao.updateStops(runId, new DelayPropagator().propagate(runDao.findById(runId).orElseThrow(), seq, minutes));
    }

    private static CommandException simulationActive(Runnable action) {
        CommandException e = assertThrows(CommandException.class, action::run);
        assertEquals(ErrorCode.SIMULATION_ACTIVE, e.code());
        return e;
    }

    // ---- trenuri ----------------------------------------------------------------------------------

    @Test
    void aDelayedTrainCannotChangeItsRoute() {
        Train original = network.createTrain("IR1621", "InterRegio", route("BRV", "PLO", "BUC"));
        delay("IR1621", 2, 10);
        int refreshesBefore = refreshes.get();

        CommandException e = simulationActive(() -> network.updateTrain("IR1621", null, route("BRV", "CLJ")));

        assertTrue(e.getMessage().contains("IR1621"));
        assertEquals(original, trainDao.findById("IR1621").orElseThrow());
        assertEquals(3, runDao.findByTrainAndDate("IR1621", TODAY).orElseThrow().stops().size());
        assertEquals(10, runDao.findByTrainAndDate("IR1621", TODAY).orElseThrow().stops().get(2).delayMinutes());
        assertEquals(refreshesBefore, refreshes.get());
    }

    @Test
    void aDelayedTrainCannotBeDeleted() {
        network.createTrain("IR1621", null, route("BRV", "PLO", "BUC"));
        delay("IR1621", 1, 5);
        int refreshesBefore = refreshes.get();

        simulationActive(() -> network.deleteTrain("IR1621"));

        assertTrue(trainDao.findById("IR1621").isPresent());
        assertTrue(runDao.findRunId("IR1621", TODAY).isPresent());
        assertEquals(refreshesBefore, refreshes.get());
    }

    @Test
    void renamingADelayedTrainIsAllowedAndKeepsItsDelays() {
        network.createTrain("IR1621", "InterRegio", route("BRV", "PLO", "BUC"));
        delay("IR1621", 1, 15);
        long runId = runDao.findRunId("IR1621", TODAY).orElseThrow();

        Train renamed = network.updateTrain("IR1621", "Rapid", null);

        assertEquals("Rapid", renamed.name());
        assertEquals(runId, runDao.findRunId("IR1621", TODAY).orElseThrow());
        assertEquals(15, runDao.findById(runId).orElseThrow().stops().get(2).delayMinutes());
    }

    @Test
    void resendingTheSameRouteOfADelayedTrainIsNotAChange() {
        network.createTrain("IR1621", null, route("BRV", "PLO", "BUC"));
        delay("IR1621", 1, 15);

        Train same = network.updateTrain("IR1621", "Rapid", route("BRV", "PLO", "BUC"));

        assertEquals("Rapid", same.name());
        assertEquals(15, runDao.findByTrainAndDate("IR1621", TODAY).orElseThrow().stops().get(2).delayMinutes());
    }

    @Test
    void onlyTheDelayedTrainIsProtected() {
        network.createTrain("IR1621", null, route("BRV", "PLO", "BUC"));
        network.createTrain("R2000", null, route("BRV", "CLJ"));
        delay("IR1621", 1, 15);

        network.updateTrain("R2000", null, route("BRV", "PLO"));
        network.deleteTrain("R2000");

        assertTrue(trainDao.findById("R2000").isEmpty());
        assertTrue(trainDao.findById("IR1621").isPresent());
    }

    @Test
    void aTrainWithoutDelaysCanChangeItsRouteAndEachPermittedChangeRefreshes() {
        network.createTrain("IR1621", null, route("BRV", "PLO", "BUC")); // 1
        network.updateTrain("IR1621", null, route("BRV", "CLJ"));        // 2
        network.deleteTrain("IR1621");                                   // 3

        assertEquals(3, refreshes.get());
        assertTrue(trainDao.findById("IR1621").isEmpty());
    }

    // ---- gări ----------------------------------------------------------------------------------------

    @Test
    void aStationWithActiveDelaysCannotChangeItsCapacity() {
        network.createTrain("IR1621", null, route("BRV", "PLO", "BUC"));
        delay("IR1621", 2, 10); // întârzierea apare la PLO și se propagă la BUC
        int refreshesBefore = refreshes.get();

        CommandException e = simulationActive(() -> network.updateStation("PLO", null, 5));
        simulationActive(() -> network.updateStation("BUC", "Nord", 9));

        assertTrue(e.getMessage().contains("IR1621"));
        assertEquals(2, stationDao.findById("PLO").orElseThrow().platforms());
        assertEquals(8, stationDao.findById("BUC").orElseThrow().platforms());
        assertEquals("București Nord", stationDao.findById("BUC").orElseThrow().name());
        assertEquals(refreshesBefore, refreshes.get());
    }

    @Test
    void aStationBeforeTheDelayOrOffTheRouteCanStillChangeItsCapacity() {
        network.createTrain("IR1621", null, route("BRV", "PLO", "BUC"));
        delay("IR1621", 2, 10);

        network.updateStation("BRV", null, 6); // trenul n-are întârziere la BRV
        network.updateStation("CLJ", null, 3); // gara nu e pe traseu

        assertEquals(6, stationDao.findById("BRV").orElseThrow().platforms());
        assertEquals(3, stationDao.findById("CLJ").orElseThrow().platforms());
        assertEquals(3, refreshes.get()); // 1 la createTrain + 2 schimbări de capacitate
    }

    @Test
    void renamingAStationWithActiveDelaysIsAllowedAndDoesNotRefresh() {
        network.createTrain("IR1621", null, route("BRV", "PLO", "BUC"));
        delay("IR1621", 1, 10);
        int refreshesBefore = refreshes.get();

        network.updateStation("PLO", "Ploiești Vest", null);
        network.updateStation("PLO", null, 2); // aceeași capacitate: nu e o schimbare

        assertEquals("Ploiești Vest", stationDao.findById("PLO").orElseThrow().name());
        assertEquals(refreshesBefore, refreshes.get());
    }

    @Test
    void aStationCapacityChangeWithoutDelaysRefreshesTheSimulation() {
        network.createTrain("IR1621", null, route("BRV", "PLO", "BUC"));
        int refreshesBefore = refreshes.get();

        network.updateStation("PLO", null, 1);

        assertEquals(1, stationDao.findById("PLO").orElseThrow().platforms());
        assertEquals(refreshesBefore + 1, refreshes.get());
    }

    @Test
    void withoutDailyRunsNothingIsProtected() {
        NetworkService plain = new NetworkService(InMemoryUserDao.transactor(), stationDao, trainDao);
        plain.createTrain("T1", null, route("BRV", "BUC"));

        plain.updateStation("BRV", null, 9);
        plain.updateTrain("T1", null, route("BRV", "PLO"));
        plain.deleteTrain("T1");

        assertEquals(9, stationDao.findById("BRV").orElseThrow().platforms());
    }
}