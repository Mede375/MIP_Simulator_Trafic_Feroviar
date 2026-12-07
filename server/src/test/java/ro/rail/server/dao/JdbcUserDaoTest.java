package ro.rail.server.dao;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.sql.Statement;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import ro.rail.common.model.Role;
import ro.rail.common.model.User;
import ro.rail.server.db.Database;
import ro.rail.server.db.DatabaseException;
import ro.rail.server.db.SchemaInitializer;

class JdbcUserDaoTest {

    @TempDir
    Path dir;

    private Database db;
    private UserDao userDao;

    @BeforeEach
    void setUp() {
        db = new Database("jdbc:sqlite:" + dir.resolve("rail.db"));
        new SchemaInitializer(db).ensureSchema();
        userDao = new JdbcUserDao(db);
    }

    @Test
    void insertFindByIdFindByUsernameAndFindAll() {
        User created = db.inTransaction(() ->
                userDao.insert(User.newUser("op_brasov", "pbkdf2$1000$salt$hash", Role.OPERATOR)));

        assertTrue(created.id() > 0);
        assertTrue(created.active());

        Optional<User> byId = db.inTransaction(() -> userDao.findById(created.id()));
        assertTrue(byId.isPresent());
        assertEquals("op_brasov", byId.get().username());
        assertEquals(Role.OPERATOR, byId.get().role());

        Optional<User> byUsername = db.inTransaction(() -> userDao.findByUsername("op_brasov"));
        assertTrue(byUsername.isPresent());
        assertEquals(created.id(), byUsername.get().id());

        List<User> all = db.inTransaction(() -> userDao.findAll());
        assertEquals(1, all.size());
    }

    @Test
    void insertRejectsDuplicateUsername() {
        db.inTransaction(() ->
                userDao.insert(User.newUser("admin", "pbkdf2$1000$s1$h1", Role.ADMIN)));

        assertThrows(DatabaseException.class, () -> db.inTransaction(() ->
                userDao.insert(User.newUser("admin", "pbkdf2$1000$s2$h2", Role.VIEWER))));
    }

    @Test
    void updateRoleAndDeactivateUser() {
        User u = db.inTransaction(() ->
                userDao.insert(User.newUser("viewer1", "pbkdf2$1000$s$h", Role.VIEWER)));

        assertTrue(db.inTransaction(() -> userDao.updateRole(u.id(), Role.OPERATOR)));
        assertTrue(db.inTransaction(() -> userDao.setActive(u.id(), false)));

        User updated = db.inTransaction(() -> userDao.findById(u.id())).orElseThrow();
        assertEquals(Role.OPERATOR, updated.role());
        assertFalse(updated.active());
    }

    @Test
    void deleteFailsWhenUserHasDelayEvent() {
        User u = db.inTransaction(() ->
                userDao.insert(User.newUser("op1", "pbkdf2$1000$s$h", Role.OPERATOR)));

        db.inTransaction(() -> {
            try (Statement st = db.connection().createStatement()) {
                st.execute("INSERT INTO station VALUES ('BRV', 'Brașov', 4)");
                st.execute("INSERT INTO station VALUES ('BUC', 'București', 6)");
                st.execute("INSERT INTO train VALUES ('IR1', 'IR 1')");
                st.execute("INSERT INTO route_stop VALUES ('IR1', 1, 'BRV', NULL, 480)");
                st.execute("INSERT INTO route_stop VALUES ('IR1', 2, 'BUC', 600, NULL)");
                st.execute("INSERT INTO train_run (train_id, service_date) VALUES ('IR1', '2026-12-07')");
                st.execute("INSERT INTO delay_event (run_id, seq, minutes, kind, user_id, created_at) "
                        + "VALUES (1, 1, 10, 'MANUAL', " + u.id() + ", '2026-12-07T10:00:00Z')");
            }
            return null;
        });

        assertThrows(DatabaseException.class, () -> db.inTransaction(() -> userDao.delete(u.id())));
        assertTrue(db.inTransaction(() -> userDao.setActive(u.id(), false)));
        assertFalse(db.inTransaction(() -> userDao.findById(u.id())).orElseThrow().active());
    }
}