package ro.rail.server.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import ro.rail.common.model.DayTime;
import ro.rail.common.model.RouteStop;
import ro.rail.common.model.Role;
import ro.rail.common.model.Station;
import ro.rail.common.model.Train;
import ro.rail.common.model.TrainRun;
import ro.rail.common.model.User;
import ro.rail.server.command.CommandException;
import ro.rail.server.dao.JdbcAppMetaDao;
import ro.rail.server.dao.JdbcStationDao;
import ro.rail.server.dao.JdbcTrainDao;
import ro.rail.server.dao.JdbcTrainRunDao;
import ro.rail.server.dao.JdbcUserDao;
import ro.rail.server.db.Database;
import ro.rail.server.db.SchemaInitializer;
import ro.rail.server.importer.ImportService;

/** Trenuri și trasee peste SQLite real: circulația zilei, ștergere în cascadă, reîncărcarea simulării. */
class NetworkServiceTrainDatabaseTest {

    private static final LocalDate TODAY = LocalDate.of(2026, 11, 16);

    @TempDir
    Path dir;

    private Database db;
    private JdbcTrainDao trainDao;
    private JdbcTrainRunDao runDao;
    private SimulationService simulation;
    private long userId;
    private NetworkService network;

    private static List<RouteStop> route(String... stations) {
        java.util.ArrayList<RouteStop> stops = new java.util.ArrayList<>();
        for (int i = 0; i < stations.length; i++) {
            DayTime arrival = i == 0 ? null : DayTime.of(8 + i, 0);
            DayTime departure = i == stations.length - 1 ? null : DayTime.of(8 + i, 5);
            stops.add(new RouteStop(i + 1, stations[i], arrival, departure));
        }
        return stops;
    }

    @BeforeEach
    void setUp() {
        db = new Database("jdbc:sqlite:" + dir.resolve("rail.db"));
        new SchemaInitializer(db).ensureSchema();
        JdbcStationDao stationDao = new JdbcStationDao(db);
        trainDao = new JdbcTrainDao(db);
        runDao = new JdbcTrainRunDao(db, trainDao);
        JdbcAppMetaDao metaDao = new JdbcAppMetaDao(db);
        DailyRunService dailyRuns = new DailyRunService(db, trainDao, runDao, metaDao);
        JdbcUserDao userDao = new JdbcUserDao(db);
        userId = db.inTransaction(() -> {
            stationDao.insert(new Station("BRV", "Brașov", 4));
            stationDao.insert(new Station("PLO", "Ploiești", 2));
            stationDao.insert(new Station("BUC", "București Nord", 8));
            stationDao.insert(new Station("CLJ", "Cluj-Napoca", 6));
            metaDao.put(ImportService.KEY_CURRENT_SERVICE_DATE, TODAY.toString());
            return userDao.insert(User.newUser("operator1", "pbkdf2$1$a$b", Role.OPERATOR)).id();
        });
        simulation = new SimulationService(new DatabaseRunStore(db, dailyRuns, runDao),
                new ManualSimulationClock(DayTime.of(0, 0)));
        simulation.start();
        network = new NetworkService(db, stationDao, trainDao, runDao, dailyRuns, simulation::start);
    }

    private List<TrainRun> todaysRunsFromDatabase() {
        return db.inTransaction(() -> runDao.findByDate(TODAY));
    }

    @Test
    void aNewTrainAppearsInTodaysSimulation() {
        network.createTrain("IR1621", "InterRegio", route("BRV", "PLO", "BUC"));

        assertEquals(1, todaysRunsFromDatabase().size());
        TrainRun run = simulation.run("IR1621").orElseThrow();
        assertEquals(3, run.stops().size());
        assertEquals(0, run.stops().get(2).delayMinutes());
    }

    @Test
    void anInvalidTrainLeavesNothingInTheDatabase() {
        assertThrows(CommandException.class, () -> network.createTrain("T1", null, route("BRV", "XXX")));
        assertThrows(CommandException.class, () -> network.createTrain("T1", null, route("BRV", "BUC", "BRV")));
        assertThrows(IllegalArgumentException.class, () -> network.createTrain("T1", null, route("BRV")));

        assertTrue(db.inTransaction(trainDao::findAll).isEmpty());
        assertTrue(todaysRunsFromDatabase().isEmpty());
        assertTrue(simulation.runs().isEmpty());
    }

    @Test
    void changingTheRouteRebuildsTodaysRunAndDropsItsDelays() {
        network.createTrain("IR1621", null, route("BRV", "PLO", "BUC"));
        simulation.addDelay("IR1621", "BRV", 20, userId);
        assertEquals(20, simulation.run("IR1621").orElseThrow().stops().get(2).delayMinutes());

        network.updateTrain("IR1621", null, route("BRV", "CLJ"));

        TrainRun fromDb = todaysRunsFromDatabase().get(0);
        assertEquals(2, fromDb.stops().size());
        assertEquals("CLJ", fromDb.stops().get(1).stationId());
        assertEquals(0, fromDb.stops().get(1).delayMinutes());
        assertEquals(fromDb, simulation.run("IR1621").orElseThrow());
        assertEquals(1, todaysRunsFromDatabase().size());
    }

    @Test
    void aFailedUpdateChangesNeitherTheRouteNorTheRun() {
        network.createTrain("IR1621", null, route("BRV", "PLO", "BUC"));
        Train before = network.getTrain("IR1621");
        TrainRun runBefore = todaysRunsFromDatabase().get(0);

        assertThrows(CommandException.class, () -> network.updateTrain("IR1621", null, route("BRV", "XXX")));

        assertEquals(before, network.getTrain("IR1621"));
        assertEquals(runBefore, todaysRunsFromDatabase().get(0));
    }

    @Test
    void deletingATrainRemovesItsRunsAndItsDelayHistory() {
        network.createTrain("IR1621", null, route("BRV", "PLO", "BUC"));
        network.createTrain("R2000", null, route("BRV", "CLJ"));
        simulation.addDelay("IR1621", "PLO", 10, userId);

        network.deleteTrain("IR1621");

        assertTrue(db.inTransaction(() -> trainDao.findById("IR1621")).isEmpty());
        assertEquals(1, todaysRunsFromDatabase().size());
        assertTrue(simulation.run("IR1621").isEmpty());
        assertTrue(simulation.run("R2000").isPresent());
        // gările trenului șters sunt libere, cele folosite de alt tren nu
        network.deleteStation("BUC");
        assertThrows(CommandException.class, () -> network.deleteStation("BRV"));
    }

    @Test
    void theNetworkSurvivesARestart() {
        network.createTrain("IR1621", "InterRegio", route("BRV", "PLO", "BUC"));
        Database other = new Database(db.url());
        JdbcTrainDao otherTrains = new JdbcTrainDao(other);

        Train reloaded = other.inTransaction(() -> otherTrains.findById("IR1621")).orElseThrow();

        assertEquals(route("BRV", "PLO", "BUC"), reloaded.stops());
        assertEquals("InterRegio", reloaded.name());
    }
}