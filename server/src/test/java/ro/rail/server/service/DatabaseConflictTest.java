package ro.rail.server.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import ro.rail.common.model.Conflict;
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
import ro.rail.server.dao.ConflictDao;
import ro.rail.server.dao.DelayEventDao;
import ro.rail.server.dao.JdbcAppMetaDao;
import ro.rail.server.dao.JdbcConflictDao;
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

/** Conflictele peste SQLite real: ce se scrie, ce se reîncarcă la repornire și rollback la eroare. */
class DatabaseConflictTest {

    private static final LocalDate DAY = LocalDate.of(2026, 12, 28);

    @TempDir
    Path dir;

    private Database db;
    private TrainRunDao runDao;
    private DelayEventDao eventDao;
    private ConflictDao conflictDao;
    private DailyRunService daily;
    private JdbcStationDao stationDao;
    private long userId;

    @BeforeEach
    void setUp() {
        db = new Database("jdbc:sqlite:" + dir.resolve("rail.db"));
        new SchemaInitializer(db).ensureSchema();
        TrainDao trainDao = new JdbcTrainDao(db);
        runDao = new JdbcTrainRunDao(db, trainDao);
        eventDao = new JdbcDelayEventDao(db);
        conflictDao = new JdbcConflictDao(db);
        AppMetaDao metaDao = new JdbcAppMetaDao(db);
        daily = new DailyRunService(db, trainDao, runDao, metaDao);
        stationDao = new JdbcStationDao(db);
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
    }

    private SimulationService newService(DelayEventDao events, ConflictDao conflicts) {
        DatabaseRunStore store = new DatabaseRunStore(db, daily, runDao, events, conflicts, stationDao);
        SimulationService service = new SimulationService(store, new ManualSimulationClock(DayTime.of(7, 0)),
                new DelayPropagator(), new ConflictResolver());
        service.start();
        return service;
    }

    private TrainRun runFromDb(String trainId) {
        return db.inTransaction(() -> runDao.findByTrainAndDate(trainId, DAY).orElseThrow());
    }

    private long runId(String trainId) {
        return db.inTransaction(() -> runDao.findRunId(trainId, DAY).orElseThrow());
    }

    @Test
    void stationCapacitiesAreReadFromTheStationTable() {
        DatabaseRunStore store = new DatabaseRunStore(db, daily, runDao);

        assertEquals(java.util.Map.of("BRV", 4, "PLO", 1, "BUC", 8), store.stationCapacities());
    }

    @Test
    void theConflictIsStoredWithWantedGrantedAndCapacity() {
        newService(eventDao, conflictDao).addDelay("T1", "BRV", 8, userId);

        List<Conflict> stored = db.inTransaction(() -> conflictDao.findByRunId(runId("T2")));
        assertEquals(1, stored.size());
        Conflict c = stored.get(0);
        assertEquals("PLO", c.stationId());
        assertEquals("T2", c.trainId());
        assertEquals(2, c.seq());
        assertEquals(DayTime.of(9, 10), c.desiredTime());
        assertEquals(DayTime.of(9, 13), c.grantedTime());
        assertEquals(3, c.extraDelayMinutes());
        assertEquals(1, query("SELECT capacity FROM conflict"));
        assertEquals(1, query("SELECT COUNT(*) FROM conflict"));
    }

    @Test
    void theConflictDelayIsLoggedAsConflictTypeLinkedToTheConflictAndWithoutUser() {
        newService(eventDao, conflictDao).addDelay("T1", "BRV", 8, userId);

        List<DelayEvent> t2Events = db.inTransaction(() -> eventDao.findByRunId(runId("T2")));
        assertEquals(List.of(new DelayEvent("T2", DAY, 2, "PLO", 3, DelayType.CONFLICT)), t2Events);
        assertEquals(1, query("SELECT COUNT(*) FROM delay_event WHERE kind = 'CONFLICT' AND conflict_id IS NOT NULL "
                + "AND user_id IS NULL AND conflict_id = (SELECT id FROM conflict)"));
    }

    @Test
    void theManualDelayIsLoggedForTheUserAndTheOtherTrainIsShiftedInRunStop() {
        newService(eventDao, conflictDao).addDelay("T1", "BRV", 8, userId);

        List<DelayEvent> t1Events = db.inTransaction(() -> eventDao.findByRunId(runId("T1")));
        assertEquals(List.of(new DelayEvent("T1", DAY, 1, "BRV", 8, DelayType.MANUAL)), t1Events);
        assertEquals(1, query("SELECT COUNT(*) FROM delay_event WHERE kind = 'MANUAL' AND user_id = " + userId
                + " AND conflict_id IS NULL"));
        TrainRun t2 = runFromDb("T2");
        assertEquals(DayTime.of(9, 13), t2.stopAt(2).actualArrival());
        assertEquals(DayTime.of(9, 18), t2.stopAt(2).actualDeparture());
        assertEquals(DayTime.of(11, 18), t2.stopAt(3).actualArrival());
        assertEquals(DayTime.of(9, 10), t2.stopAt(2).plannedArrival());
        assertEquals(8, runFromDb("T1").stopAt(3).delayMinutes());
    }

    @Test
    void aRestartedServerSeesTheConflictDelay() {
        newService(eventDao, conflictDao).addDelay("T1", "BRV", 8, userId);

        SimulationService restarted = newService(eventDao, conflictDao);

        assertEquals(3, restarted.run("T2").orElseThrow().stopAt(3).delayMinutes());
        assertEquals(8, restarted.run("T1").orElseThrow().stopAt(3).delayMinutes());
    }

    @Test
    void whenTheConflictInsertFailsEverythingIsRolledBack() {
        ConflictDao failing = new JdbcConflictDao(db) {
            @Override
            public long insert(Conflict conflict, long runId, int capacity, String detectedAt) {
                throw new DatabaseException("eroare simulată la scrierea conflictului");
            }
        };
        SimulationService service = newService(eventDao, failing);
        List<TrainRun> before = service.runs();

        assertThrows(DatabaseException.class, () -> service.addDelay("T1", "BRV", 8, userId));

        assertEquals(before, service.runs());
        assertEquals(0, runFromDb("T1").stopAt(3).delayMinutes());
        assertEquals(0, runFromDb("T2").stopAt(3).delayMinutes());
        assertEquals(0, query("SELECT COUNT(*) FROM delay_event"));
        assertEquals(0, query("SELECT COUNT(*) FROM conflict"));
    }

    @Test
    void whenTheConflictDelayLogFailsTheConflictRowIsRolledBackToo() {
        DelayEventDao failingOnConflict = new JdbcDelayEventDao(db) {
            @Override
            public long insert(DelayEvent event, long runId, Long userId, Long conflictId, String createdAt) {
                if (event.type() == DelayType.CONFLICT) {
                    throw new DatabaseException("eroare simulată la jurnalul conflictului");
                }
                return super.insert(event, runId, userId, conflictId, createdAt);
            }
        };
        SimulationService service = newService(failingOnConflict, conflictDao);

        assertThrows(DatabaseException.class, () -> service.addDelay("T1", "BRV", 8, userId));

        assertEquals(0, query("SELECT COUNT(*) FROM conflict"));
        assertEquals(0, query("SELECT COUNT(*) FROM delay_event"));
        assertEquals(0, runFromDb("T1").stopAt(3).delayMinutes());
        assertEquals(0, runFromDb("T2").stopAt(3).delayMinutes());
    }

    @Test
    void aDelayWithoutConflictsWritesNoConflictRows() {
        newService(eventDao, conflictDao).addDelay("T1", "BRV", 3, userId);

        assertEquals(0, query("SELECT COUNT(*) FROM conflict"));
        assertEquals(1, query("SELECT COUNT(*) FROM delay_event"));
        assertTrue(runFromDb("T2").stopAt(3).delayMinutes() == 0);
    }

    private int query(String sql) {
        return db.inTransaction(() -> {
            try (PreparedStatement ps = db.connection().prepareStatement(sql); ResultSet rs = ps.executeQuery()) {
                rs.next();
                return rs.getInt(1);
            } catch (SQLException e) {
                throw new DatabaseException("interogare de test eșuată: " + sql, e);
            }
        });
    }
}