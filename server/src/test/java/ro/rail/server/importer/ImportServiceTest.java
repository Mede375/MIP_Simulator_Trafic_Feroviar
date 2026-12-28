package ro.rail.server.importer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import ro.rail.common.model.Role;
import ro.rail.common.model.User;
import ro.rail.server.dao.AppMetaDao;
import ro.rail.server.dao.JdbcAppMetaDao;
import ro.rail.server.dao.JdbcStationDao;
import ro.rail.server.dao.JdbcTrainDao;
import ro.rail.server.dao.JdbcTrainRunDao;
import ro.rail.server.dao.JdbcUserDao;
import ro.rail.server.dao.StationDao;
import ro.rail.server.dao.TrainDao;
import ro.rail.server.dao.TrainRunDao;
import ro.rail.server.dao.UserDao;
import ro.rail.server.db.Database;
import ro.rail.server.db.SchemaInitializer;
import ro.rail.server.importer.ImportBundle.StationData;
import ro.rail.server.importer.ImportBundle.StopData;
import ro.rail.server.importer.ImportBundle.TrainData;

class ImportServiceTest {

    private static final Clock CLOCK =
            Clock.fixed(Instant.parse("2026-12-07T08:30:15Z"), ZoneId.of("UTC"));
    private static final LocalDate TODAY = LocalDate.of(2026, 12, 7);

    @TempDir
    Path dir;

    private Database db;
    private StationDao stationDao;
    private TrainDao trainDao;
    private TrainRunDao runDao;
    private AppMetaDao metaDao;
    private UserDao userDao;
    private ImportService service;

    @BeforeEach
    void setUp() {
        db = new Database("jdbc:sqlite:" + dir.resolve("rail.db"));
        new SchemaInitializer(db).ensureSchema();
        stationDao = new JdbcStationDao(db);
        trainDao = new JdbcTrainDao(db);
        runDao = new JdbcTrainRunDao(db, trainDao);
        metaDao = new JdbcAppMetaDao(db);
        userDao = new JdbcUserDao(db);
        service = new ImportService(db, stationDao, trainDao, runDao, metaDao, new DataValidator(), CLOCK);
    }

    private static ImportBundle bundle() {
        return new ImportBundle(
                List.of(new StationData("BRV", "Brașov", 4), new StationData("PRE", "Predeal", 3),
                        new StationData("BUC", "București Nord", 8)),
                List.of(new TrainData("IR1621", "Intercity", List.of(
                        new StopData("BRV", null, "08:00"),
                        new StopData("PRE", "08:25", "08:28"),
                        new StopData("BUC", "10:30", null)))));
    }

    private static ImportBundle otherBundle() {
        return new ImportBundle(
                List.of(new StationData("CLJ", "Cluj-Napoca", 6), new StationData("ORA", "Oradea", 4)),
                List.of(new TrainData("R2001", null, List.of(
                        new StopData("CLJ", null, "06:00"), new StopData("ORA", "08:10", null)))));
    }

    private int count(String sql) {
        return db.inTransaction(() -> {
            try (var st = db.connection().createStatement(); var rs = st.executeQuery(sql)) {
                rs.next();
                return rs.getInt(1);
            }
        });
    }

    @Test
    void initOnAnEmptyDatabaseImportsEverythingAndGeneratesTodaysRuns() {
        ImportResult result = service.importBundle(bundle(), ImportMode.INIT);

        assertEquals(new ImportResult(3, 1, 1), result);
        assertEquals(3, db.inTransaction(() -> stationDao.findAll()).size());
        assertEquals(1, db.inTransaction(() -> trainDao.findAll()).size());
        var runs = db.inTransaction(() -> runDao.findByDate(TODAY));
        assertEquals(1, runs.size());
        assertTrue(runs.get(0).stops().stream().allMatch(s -> s.delayMinutes() == 0));
    }

    @Test
    void importWritesTheMetadata() {
        service.importBundle(bundle(), ImportMode.INIT);

        assertEquals(Optional.of("2026-12-07"),
                db.inTransaction(() -> metaDao.get(ImportService.KEY_CURRENT_SERVICE_DATE)));
        assertEquals(Optional.of("2026-12-07T08:30:15"),
                db.inTransaction(() -> metaDao.get(ImportService.KEY_INITIALIZED_AT)));
        assertEquals(Optional.of("1"), db.inTransaction(() -> metaDao.get("schema_version")));
    }

    @Test
    void initOnAPopulatedDatabaseIsRefusedAndChangesNothing() {
        service.importBundle(bundle(), ImportMode.INIT);

        ImportException e = assertThrows(ImportException.class,
                () -> service.importBundle(otherBundle(), ImportMode.INIT));

        assertTrue(e.getMessage().contains("--reset"));
        assertEquals(3, count("SELECT COUNT(*) FROM station"));
        assertEquals(1, count("SELECT COUNT(*) FROM train"));
        assertEquals(0, count("SELECT COUNT(*) FROM station WHERE id = 'CLJ'"));
    }

    @Test
    void resetReplacesTheRailwayDataButKeepsTheUsers() {
        service.importBundle(bundle(), ImportMode.INIT);
        db.inTransaction(() -> userDao.insert(User.newUser("admin", "pbkdf2$1$salt$hash", Role.ADMIN)));

        ImportResult result = service.importBundle(otherBundle(), ImportMode.RESET);

        assertEquals(new ImportResult(2, 1, 1), result);
        assertEquals(2, count("SELECT COUNT(*) FROM station"));
        assertEquals(0, count("SELECT COUNT(*) FROM station WHERE id = 'BRV'"));
        assertEquals(1, count("SELECT COUNT(*) FROM train WHERE id = 'R2001'"));
        assertEquals(1, count("SELECT COUNT(*) FROM train_run"));
        assertEquals(2, count("SELECT COUNT(*) FROM run_stop"));
        assertEquals(1, count("SELECT COUNT(*) FROM app_user"));
    }

    @Test
    void resetOnAnEmptyDatabaseJustImports() {
        assertEquals(new ImportResult(3, 1, 1), service.importBundle(bundle(), ImportMode.RESET));
    }

    @Test
    void resetWithInvalidDataKeepsTheOldData() {
        service.importBundle(bundle(), ImportMode.INIT);
        ImportBundle invalid = new ImportBundle(
                List.of(new StationData("CLJ", "Cluj-Napoca", 0)), List.of());

        ImportException e = assertThrows(ImportException.class,
                () -> service.importBundle(invalid, ImportMode.RESET));

        assertEquals(1, e.errors().size());
        assertEquals(3, count("SELECT COUNT(*) FROM station"));
        assertEquals(1, count("SELECT COUNT(*) FROM train"));
    }

    @Test
    void invalidDataOnAnEmptyDatabaseWritesNothing() {
        ImportBundle invalid = new ImportBundle(List.of(new StationData("A", "A", 1)),
                List.of(new TrainData("T", null, List.of(new StopData("XXX", null, "08:00"),
                        new StopData("A", "09:00", null)))));

        assertThrows(ImportException.class, () -> service.importBundle(invalid, ImportMode.INIT));

        assertEquals(0, count("SELECT COUNT(*) FROM station"));
        assertEquals(0, count("SELECT COUNT(*) FROM app_meta WHERE key = 'initialized_at'"));
    }

    @Test
    void importingTheSameDataTwiceWithResetDoesNotDuplicate() {
        service.importBundle(bundle(), ImportMode.INIT);
        service.importBundle(bundle(), ImportMode.RESET);

        assertEquals(3, count("SELECT COUNT(*) FROM station"));
        assertEquals(1, count("SELECT COUNT(*) FROM train_run"));
        assertEquals(3, count("SELECT COUNT(*) FROM route_stop"));
    }
}