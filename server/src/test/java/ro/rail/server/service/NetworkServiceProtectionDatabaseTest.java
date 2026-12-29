package ro.rail.server.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import ro.rail.common.model.Conflict;
import ro.rail.common.model.DayTime;
import ro.rail.common.model.Role;
import ro.rail.common.model.RouteStop;
import ro.rail.common.model.Station;
import ro.rail.common.model.Train;
import ro.rail.common.model.TrainRun;
import ro.rail.common.model.User;
import ro.rail.common.protocol.ErrorCode;
import ro.rail.server.command.CommandException;
import ro.rail.server.dao.JdbcAppMetaDao;
import ro.rail.server.dao.JdbcConflictDao;
import ro.rail.server.dao.JdbcStationDao;
import ro.rail.server.dao.JdbcTrainDao;
import ro.rail.server.dao.JdbcTrainRunDao;
import ro.rail.server.dao.JdbcUserDao;
import ro.rail.server.db.Database;
import ro.rail.server.db.SchemaInitializer;
import ro.rail.server.importer.ImportService;

/** T28 peste SQLite real: protecția cu SIMULATION_ACTIVE și conflictele găsite după schimbarea rețelei. */
class NetworkServiceProtectionDatabaseTest {

    private static final LocalDate TODAY = LocalDate.of(2026, 11, 16);

    @TempDir
    Path dir;

    private Database db;
    private JdbcStationDao stationDao;
    private JdbcTrainDao trainDao;
    private JdbcTrainRunDao runDao;
    private JdbcConflictDao conflictDao;
    private SimulationService simulation;
    private NetworkService network;
    private long userId;

    /** BRV/CLJ → PLO: sosire la PLO la 09:00 (ultima oprire). */
    private static List<RouteStop> toPlo(String origin) {
        return List.of(new RouteStop(1, origin, null, DayTime.of(8, 5)),
                new RouteStop(2, "PLO", DayTime.of(9, 0), null));
    }

    @BeforeEach
    void setUp() {
        db = new Database("jdbc:sqlite:" + dir.resolve("rail.db"));
        new SchemaInitializer(db).ensureSchema();
        stationDao = new JdbcStationDao(db);
        trainDao = new JdbcTrainDao(db);
        runDao = new JdbcTrainRunDao(db, trainDao);
        conflictDao = new JdbcConflictDao(db);
        JdbcAppMetaDao metaDao = new JdbcAppMetaDao(db);
        DailyRunService dailyRuns = new DailyRunService(db, trainDao, runDao, metaDao);
        JdbcUserDao userDao = new JdbcUserDao(db);
        userId = db.inTransaction(() -> {
            stationDao.insert(new Station("BRV", "Brașov", 4));
            stationDao.insert(new Station("CLJ", "Cluj-Napoca", 6));
            stationDao.insert(new Station("PLO", "Ploiești", 2));
            metaDao.put(ImportService.KEY_CURRENT_SERVICE_DATE, TODAY.toString());
            return userDao.insert(User.newUser("operator1", "pbkdf2$1$a$b", Role.OPERATOR)).id();
        });
        simulation = new SimulationService(new DatabaseRunStore(db, dailyRuns, runDao),
                new ManualSimulationClock(DayTime.of(0, 0)), new DelayPropagator(), new ConflictResolver());
        simulation.start();
        network = new NetworkService(db, stationDao, trainDao, runDao, dailyRuns, simulation::refreshAfterChange);
    }

    private List<TrainRun> todaysRuns() {
        return db.inTransaction(() -> runDao.findByDate(TODAY));
    }

    private List<Conflict> storedConflicts() {
        return db.inTransaction(() -> new ArrayList<>(conflictDao.findByDate(TODAY)));
    }

    private static CommandException simulationActive(Runnable action) {
        CommandException e = assertThrows(CommandException.class, action::run);
        assertEquals(ErrorCode.SIMULATION_ACTIVE, e.code());
        return e;
    }

    @Test
    void aDelayedTrainKeepsItsRouteItsRunAndItsDelaysInTheDatabase() {
        network.createTrain("IR1621", null, toPlo("BRV"));
        simulation.addDelay("IR1621", "BRV", 20, userId);
        TrainRun before = todaysRuns().get(0);
        Train trainBefore = network.getTrain("IR1621");

        simulationActive(() -> network.updateTrain("IR1621", null, toPlo("CLJ")));
        simulationActive(() -> network.deleteTrain("IR1621"));

        assertEquals(trainBefore, network.getTrain("IR1621"));
        assertEquals(before, todaysRuns().get(0));
        assertEquals(20, todaysRuns().get(0).stops().get(1).delayMinutes());
        assertEquals(before, simulation.run("IR1621").orElseThrow());
    }

    @Test
    void aStationWithActiveDelaysKeepsItsCapacityInTheDatabase() {
        network.createTrain("IR1621", null, toPlo("BRV"));
        simulation.addDelay("IR1621", "BRV", 20, userId);

        simulationActive(() -> network.updateStation("PLO", null, 5));

        assertEquals(2, network.getStation("PLO").platforms());
        network.updateStation("PLO", "Ploiești Sud", null); // redenumirea rămâne permisă
        assertEquals("Ploiești Sud", network.getStation("PLO").name());
    }

    @Test
    void aNewTrainThatOverlapsAnotherOneGetsItsConflictResolvedAndStored() {
        network.updateStation("PLO", null, 1);
        network.createTrain("A", null, toPlo("BRV"));
        assertTrue(storedConflicts().isEmpty());

        network.createTrain("B", null, toPlo("CLJ")); // sosește la PLO tot la 09:00, gara are o singură linie

        List<Conflict> stored = storedConflicts();
        assertEquals(1, stored.size());
        assertEquals("B", stored.get(0).trainId());
        assertEquals("PLO", stored.get(0).stationId());
        TrainRun b = todaysRuns().stream().filter(r -> r.train().id().equals("B")).findFirst().orElseThrow();
        assertTrue(b.stops().get(1).delayMinutes() > 0);
        assertEquals(b, simulation.run("B").orElseThrow());
        assertEquals(0, simulation.run("A").orElseThrow().stops().get(1).delayMinutes());
        // a doua verificare nu mai găsește nimic
        assertTrue(simulation.refreshAfterChange().isEmpty());
        assertEquals(1, storedConflicts().size());
    }

    @Test
    void reducingACapacityCreatesConflictsAndThenProtectsTheStation() {
        network.createTrain("A", null, toPlo("BRV"));
        network.createTrain("B", null, toPlo("CLJ"));
        assertTrue(storedConflicts().isEmpty()); // PLO are 2 linii: încap amândouă

        network.updateStation("PLO", null, 1);

        assertEquals(1, storedConflicts().size());
        assertEquals("B", storedConflicts().get(0).trainId());
        // B are acum întârziere la PLO, deci capacitatea gării nu se mai poate schimba
        simulationActive(() -> network.updateStation("PLO", null, 2));
        assertEquals(1, network.getStation("PLO").platforms());
    }
}