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
import ro.rail.common.model.Conflict;
import ro.rail.common.model.DayTime;
import ro.rail.common.model.Role;
import ro.rail.common.model.RouteStop;
import ro.rail.common.model.Station;
import ro.rail.common.model.Train;
import ro.rail.common.model.User;
import ro.rail.server.dao.AppMetaDao;
import ro.rail.server.dao.JdbcAppMetaDao;
import ro.rail.server.dao.JdbcStationDao;
import ro.rail.server.dao.JdbcTrainDao;
import ro.rail.server.dao.JdbcTrainRunDao;
import ro.rail.server.dao.JdbcUserDao;
import ro.rail.server.dao.TrainDao;
import ro.rail.server.dao.TrainRunDao;
import ro.rail.server.db.Database;
import ro.rail.server.db.SchemaInitializer;
import ro.rail.server.importer.ImportService;

/** Conflictele citite din SQLite real, după ce au fost scrise de ADD_DELAY. */
class DatabaseConflictSourceTest {

    private static final LocalDate DAY = LocalDate.of(2026, 12, 28);

    @TempDir
    Path dir;

    private Database db;
    private SimulationService service;
    private DatabaseConflictSource source;
    private long userId;

    @BeforeEach
    void setUp() {
        db = new Database("jdbc:sqlite:" + dir.resolve("rail.db"));
        new SchemaInitializer(db).ensureSchema();
        TrainDao trainDao = new JdbcTrainDao(db);
        TrainRunDao runDao = new JdbcTrainRunDao(db, trainDao);
        AppMetaDao metaDao = new JdbcAppMetaDao(db);
        DailyRunService daily = new DailyRunService(db, trainDao, runDao, metaDao);
        JdbcStationDao stationDao = new JdbcStationDao(db);
        JdbcUserDao userDao = new JdbcUserDao(db);

        userId = db.inTransaction(() -> {
            stationDao.insert(new Station("BRV", "Brașov", 4));
            stationDao.insert(new Station("PLO", "Ploiești Sud", 1));
            stationDao.insert(new Station("BUC", "București Nord", 8));
            trainDao.insert(new Train("T1", null, List.of(
                    new RouteStop(1, "BRV", null, DayTime.of(8, 0)),
                    new RouteStop(2, "PLO", DayTime.of(9, 0), DayTime.of(9, 5)),
                    new RouteStop(3, "BUC", DayTime.of(11, 0), null))));
            trainDao.insert(new Train("T2", null, List.of(
                    new RouteStop(1, "BRV", null, DayTime.of(8, 10)),
                    new RouteStop(2, "PLO", DayTime.of(9, 10), DayTime.of(9, 15)),
                    new RouteStop(3, "BUC", DayTime.of(11, 15), null))));
            metaDao.put(ImportService.KEY_CURRENT_SERVICE_DATE, DAY.toString());
            return userDao.insert(User.newUser("operator1", "pbkdf2$1$a$b", Role.OPERATOR)).id();
        });
        service = new SimulationService(new DatabaseRunStore(db, daily, runDao),
                new ManualSimulationClock(DayTime.of(7, 0)), new DelayPropagator(), new ConflictResolver());
        service.start();
        source = new DatabaseConflictSource(db);
    }

    @Test
    void aNewDatabaseHasNoConflicts() {
        assertTrue(source.conflictsOn(DAY).isEmpty());
    }

    @Test
    void conflictsWrittenByAddDelayAreReadBack() {
        service.addDelay("T1", "BRV", 8, userId);

        List<Conflict> conflicts = source.conflictsOn(DAY);

        assertEquals(1, conflicts.size());
        Conflict c = conflicts.get(0);
        assertEquals("PLO", c.stationId());
        assertEquals("T2", c.trainId());
        assertEquals(DAY, c.date());
        assertEquals(2, c.seq());
        assertEquals(DayTime.of(9, 10), c.desiredTime());
        assertEquals(DayTime.of(9, 13), c.grantedTime());
        assertEquals(3, c.extraDelayMinutes());
    }

    @Test
    void conflictsComeInDetectionOrder() {
        service.addDelay("T1", "BRV", 8, userId); // T2: 09:10 → 09:13
        service.addDelay("T1", "BRV", 1, userId); // T2: 09:13 → 09:14

        List<Conflict> conflicts = source.conflictsOn(DAY);

        assertEquals(2, conflicts.size());
        assertEquals(DayTime.of(9, 13), conflicts.get(0).grantedTime());
        assertEquals(DayTime.of(9, 14), conflicts.get(1).grantedTime());
    }

    @Test
    void otherDaysAreNotMixedIn() {
        service.addDelay("T1", "BRV", 8, userId);

        assertTrue(source.conflictsOn(DAY.plusDays(1)).isEmpty());
        assertTrue(source.conflictsOn(DAY.minusDays(1)).isEmpty());
    }

    @Test
    void conflictsSurviveARestart() {
        service.addDelay("T1", "BRV", 8, userId);

        assertEquals(1, new DatabaseConflictSource(db).conflictsOn(DAY).size());
    }

    @Test
    void theResultIsUnmodifiableAndNullDateIsRejected() {
        service.addDelay("T1", "BRV", 8, userId);

        assertThrows(UnsupportedOperationException.class, () -> source.conflictsOn(DAY).clear());
        assertThrows(NullPointerException.class, () -> source.conflictsOn(null));
    }
}