package ro.rail.server.auth;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import ro.rail.common.model.DayTime;
import ro.rail.common.model.Role;
import ro.rail.common.model.RouteStop;
import ro.rail.common.model.Station;
import ro.rail.common.model.Train;
import ro.rail.common.model.User;
import ro.rail.server.command.CommandException;
import ro.rail.server.dao.JdbcAppMetaDao;
import ro.rail.server.dao.JdbcStationDao;
import ro.rail.server.dao.JdbcTrainDao;
import ro.rail.server.dao.JdbcTrainRunDao;
import ro.rail.server.dao.JdbcUserDao;
import ro.rail.server.db.Database;
import ro.rail.server.db.DatabaseException;
import ro.rail.server.db.SchemaInitializer;
import ro.rail.server.importer.ImportService;
import ro.rail.server.service.DailyRunService;
import ro.rail.server.service.DatabaseRunStore;
import ro.rail.server.service.ManualSimulationClock;
import ro.rail.server.service.SimulationService;

/** Administrarea utilizatorilor peste SQLite real: persistență și „se dezactivează, nu se șterg”. */
class UserServiceDatabaseTest {

    private static final LocalDate TODAY = LocalDate.of(2026, 11, 16);

    @TempDir
    Path dir;

    private Database db;
    private JdbcUserDao userDao;
    private SessionManager sessions;
    private UserService service;
    private AuthService auth;
    private SimulationService simulation;
    private long adminId;

    @BeforeEach
    void setUp() {
        db = new Database("jdbc:sqlite:" + dir.resolve("rail.db"));
        new SchemaInitializer(db).ensureSchema();
        userDao = new JdbcUserDao(db);
        sessions = new SessionManager();
        PasswordHasher hasher = new PasswordHasher(1000);
        service = new UserService(db, userDao, hasher, sessions);
        auth = new AuthService(db, userDao, hasher, sessions);

        JdbcStationDao stationDao = new JdbcStationDao(db);
        JdbcTrainDao trainDao = new JdbcTrainDao(db);
        JdbcTrainRunDao runDao = new JdbcTrainRunDao(db, trainDao);
        JdbcAppMetaDao metaDao = new JdbcAppMetaDao(db);
        DailyRunService dailyRuns = new DailyRunService(db, trainDao, runDao, metaDao);
        adminId = db.inTransaction(() -> {
            stationDao.insert(new Station("BRV", "Brașov", 4));
            stationDao.insert(new Station("BUC", "București Nord", 8));
            trainDao.insert(new Train("IR1621", null, List.of(
                    new RouteStop(1, "BRV", null, DayTime.of(8, 0)),
                    new RouteStop(2, "BUC", DayTime.of(11, 0), null))));
            metaDao.put(ImportService.KEY_CURRENT_SERVICE_DATE, TODAY.toString());
            return userDao.insert(User.newUser("admin1", hasher.hash("Admin#123"), Role.ADMIN)).id();
        });
        simulation = new SimulationService(new DatabaseRunStore(db, dailyRuns, runDao),
                new ManualSimulationClock(DayTime.of(0, 0)));
        simulation.start();
    }

    @Test
    void createdAccountIsPersistedAndCanLogIn() {
        User created = service.createUser("dispecer.1", "Parola#123", Role.OPERATOR);

        assertTrue(created.id() > 0);
        User stored = db.inTransaction(() -> userDao.findById(created.id())).orElseThrow();
        assertEquals(Role.OPERATOR, stored.role());
        assertTrue(stored.active());
        assertFalse(stored.passwordHash().contains("Parola#123"));
        assertEquals("dispecer.1", auth.login("dispecer.1", "Parola#123").username());
    }

    @Test
    void aDuplicateNameIsRejectedAndNothingIsAdded() {
        service.createUser("dispecer.1", "Parola#123", Role.OPERATOR);

        assertThrows(CommandException.class, () -> service.createUser("DISPECER.1", "Parola#123", Role.VIEWER));

        assertEquals(2, service.listUsers().size());
    }

    @Test
    void aUserWithDelaysCannotBeDeletedButCanBeDeactivated() {
        long operatorId = service.createUser("operator1", "Operator#1", Role.OPERATOR).id();
        simulation.addDelay("IR1621", "BRV", 15, operatorId);

        // baza refuză ștergerea (delay_event îl referă), deci contul se dezactivează
        assertThrows(DatabaseException.class, () -> db.inTransaction(() -> userDao.delete(operatorId)));
        service.updateUser(adminId, operatorId, null, false, null);

        User stored = db.inTransaction(() -> userDao.findById(operatorId)).orElseThrow();
        assertFalse(stored.active());
        CommandException e = assertThrows(CommandException.class, () -> auth.login("operator1", "Operator#1"));
        assertEquals(ro.rail.common.protocol.ErrorCode.FORBIDDEN, e.code());
    }

    @Test
    void roleAndPasswordChangesArePersisted() {
        long id = service.createUser("operator1", "Operator#1", Role.OPERATOR).id();

        service.updateUser(adminId, id, Role.VIEWER, null, "ParolaNoua#9");

        User stored = db.inTransaction(() -> userDao.findById(id)).orElseThrow();
        assertEquals(Role.VIEWER, stored.role());
        assertEquals(Role.VIEWER, auth.login("operator1", "ParolaNoua#9").role());
        assertThrows(CommandException.class, () -> auth.login("operator1", "Operator#1"));
    }

    @Test
    void anUnknownUserIsNotFoundAndTheLastAdminIsProtected() {
        assertEquals(ro.rail.common.protocol.ErrorCode.NOT_FOUND, assertThrows(CommandException.class,
                () -> service.updateUser(adminId, 9999, Role.VIEWER, null, null)).code());
        long otherId = service.createUser("operator1", "Operator#1", Role.OPERATOR).id();

        assertThrows(CommandException.class, () -> service.updateUser(otherId, adminId, null, false, null));

        assertTrue(db.inTransaction(() -> userDao.findById(adminId)).orElseThrow().active());
    }
}