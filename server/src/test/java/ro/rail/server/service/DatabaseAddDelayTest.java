package ro.rail.server.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import ro.rail.common.model.DayTime;
import ro.rail.common.model.DelayEvent;
import ro.rail.common.model.DelayType;
import ro.rail.common.model.Role;
import ro.rail.common.model.RouteStop;
import ro.rail.common.model.Station;
import ro.rail.common.model.Train;
import ro.rail.common.model.TrainRun;
import ro.rail.common.model.User;
import ro.rail.server.dao.AppMetaDao;
import ro.rail.server.dao.DelayEventDao;
import ro.rail.server.dao.JdbcAppMetaDao;
import ro.rail.server.dao.JdbcDelayEventDao;
import ro.rail.server.dao.JdbcStationDao;
import ro.rail.server.dao.JdbcTrainDao;
import ro.rail.server.dao.JdbcTrainRunDao;
import ro.rail.server.dao.JdbcUserDao;
import ro.rail.server.dao.TrainDao;
import ro.rail.server.dao.TrainRunDao;
import ro.rail.server.db.Database;
import ro.rail.server.db.DatabaseException;
import ro.rail.server.db.SchemaInitializer;
import ro.rail.server.importer.ImportService;

/** ADD_DELAY peste SQLite real: ce se scrie, ce se reîncarcă la repornire și rollback la eroare. */
class DatabaseAddDelayTest {

    private static final LocalDate DAY = LocalDate.of(2026, 12, 28);

    @TempDir
    Path dir;

    private Database db;
    private TrainRunDao runDao;
    private DelayEventDao eventDao;
    private DailyRunService daily;
    private long userId;

    @BeforeEach
    void setUp() {
        db = new Database("jdbc:sqlite:" + dir.resolve("rail.db"));
        new SchemaInitializer(db).ensureSchema();
        TrainDao trainDao = new JdbcTrainDao(db);
        runDao = new JdbcTrainRunDao(db, trainDao);
        eventDao = new JdbcDelayEventDao(db);
        AppMetaDao metaDao = new JdbcAppMetaDao(db);
        daily = new DailyRunService(db, trainDao, runDao, metaDao);
        JdbcStationDao stationDao = new JdbcStationDao(db);
        JdbcUserDao userDao = new JdbcUserDao(db);

        userId = db.inTransaction(() -> {
            stationDao.insert(new Station("BRV", "Brașov", 4));
            stationDao.insert(new Station("PLO", "Ploiești Sud", 4));
            stationDao.insert(new Station("BUC", "București Nord", 8));
            trainDao.insert(new Train("IR1621", null, List.of(
                    new RouteStop(1, "BRV", null, DayTime.of(8, 0)),
                    new RouteStop(2, "PLO", DayTime.of(9, 0), DayTime.of(9, 5)),
                    new RouteStop(3, "BUC", DayTime.of(11, 0), null))));
            metaDao.put(ImportService.KEY_CURRENT_SERVICE_DATE, DAY.toString());
            return userDao.insert(User.newUser("operator1", "pbkdf2$1$a$b", Role.OPERATOR)).id();
        });
    }

    private SimulationService newService(DelayEventDao events) {
        DatabaseRunStore store = new DatabaseRunStore(db, daily, runDao, events);
        SimulationService service = new SimulationService(store, new ManualSimulationClock(DayTime.of(7, 0)));
        service.start();
        return service;
    }

    private TrainRun runFromDb() {
        return db.inTransaction(() -> runDao.findByTrainAndDate("IR1621", DAY).orElseThrow());
    }

    @Test
    void findRunIdReturnsTheIdOfTheRunOrEmpty() {
        newService(eventDao); // generează circulațiile

        Optional<Long> id = db.inTransaction(() -> runDao.findRunId("IR1621", DAY));
        Optional<Long> none = db.inTransaction(() -> runDao.findRunId("NU-EXISTA", DAY));
        Optional<Long> otherDay = db.inTransaction(() -> runDao.findRunId("IR1621", DAY.plusDays(1)));

        assertTrue(id.isPresent());
        assertEquals(Optional.empty(), none);
        assertEquals(Optional.empty(), otherDay);
    }

    @Test
    void theDelayIsWrittenToRunStopAndToTheDelayLog() {
        SimulationService service = newService(eventDao);

        service.addDelay("IR1621", "PLO", 15, userId);

        TrainRun stored = runFromDb();
        assertEquals(0, stored.stopAt(1).delayMinutes());
        assertEquals(DayTime.of(9, 15), stored.stopAt(2).actualArrival());
        assertEquals(DayTime.of(9, 20), stored.stopAt(2).actualDeparture());
        assertEquals(DayTime.of(11, 15), stored.stopAt(3).actualArrival());
        assertEquals(DayTime.of(9, 0), stored.stopAt(2).plannedArrival());

        long runId = db.inTransaction(() -> runDao.findRunId("IR1621", DAY).orElseThrow());
        List<DelayEvent> events = db.inTransaction(() -> eventDao.findByRunId(runId));
        assertEquals(1, events.size());
        assertEquals(new DelayEvent("IR1621", DAY, 2, "PLO", 15, DelayType.MANUAL), events.get(0));
    }

    @Test
    void aRestartedServerSeesTheDelay() {
        newService(eventDao).addDelay("IR1621", "BRV", 10, userId);

        SimulationService restarted = newService(eventDao);

        assertEquals(10, restarted.run("IR1621").orElseThrow().stopAt(3).delayMinutes());
    }

    @Test
    void twoDelaysAreTwoLogEntries() {
        SimulationService service = newService(eventDao);

        service.addDelay("IR1621", "PLO", 10, userId);
        service.addDelay("IR1621", "BUC", 5, userId);

        long runId = db.inTransaction(() -> runDao.findRunId("IR1621", DAY).orElseThrow());
        assertEquals(2, db.inTransaction(() -> eventDao.findByRunId(runId)).size());
        assertEquals(15, runFromDb().stopAt(3).delayMinutes());
    }

    @Test
    void whenTheLogInsertFailsTheRunStopsAreRolledBackToo() {
        DelayEventDao failing = new JdbcDelayEventDao(db) {
            @Override
            public long insert(DelayEvent event, long runId, Long userId, Long conflictId, String createdAt) {
                throw new DatabaseException("eroare simulată la scrierea jurnalului");
            }
        };
        SimulationService service = newService(failing);
        TrainRun before = service.run("IR1621").orElseThrow();

        assertThrows(DatabaseException.class, () -> service.addDelay("IR1621", "PLO", 15, userId));

        assertEquals(before, service.run("IR1621").orElseThrow());
        assertEquals(0, runFromDb().stopAt(3).delayMinutes());
        long runId = db.inTransaction(() -> runDao.findRunId("IR1621", DAY).orElseThrow());
        assertTrue(db.inTransaction(() -> eventDao.findByRunId(runId)).isEmpty());
    }

    @Test
    void anUnknownUserIdIsRejectedByTheDatabaseAndNothingIsStored() {
        SimulationService service = newService(eventDao);

        assertThrows(DatabaseException.class, () -> service.addDelay("IR1621", "PLO", 15, 9999L));

        assertEquals(0, runFromDb().stopAt(3).delayMinutes());
        assertEquals(0, service.run("IR1621").orElseThrow().stopAt(3).delayMinutes());
    }

    @Test
    void dayOverflowWritesNothing() {
        SimulationService service = newService(eventDao);

        assertThrows(ro.rail.common.model.DayOverflowException.class,
                () -> service.addDelay("IR1621", "PLO", 24 * 60, userId));

        assertEquals(0, runFromDb().stopAt(3).delayMinutes());
    }
}