package ro.rail.server.auth;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import ro.rail.common.model.Role;
import ro.rail.common.model.User;
import ro.rail.server.auth.AdminBootstrap.BootstrapException;
import ro.rail.server.auth.AdminBootstrap.Outcome;
import ro.rail.server.dao.JdbcUserDao;
import ro.rail.server.db.Database;
import ro.rail.server.db.SchemaInitializer;

/** Același comportament, cu SQLite real: persistență între două „porniri” și fără stare parțială. */
class AdminBootstrapDatabaseTest {

    @TempDir
    Path tempDir;

    private Database database;
    private JdbcUserDao users;
    private PasswordHasher hasher;

    @BeforeEach
    void setUp() {
        database = new Database("jdbc:sqlite:" + tempDir.resolve("test.db"));
        new SchemaInitializer(database).ensureSchema();
        users = new JdbcUserDao(database);
        hasher = new PasswordHasher(1000);
    }

    private AdminBootstrap startServer() {
        return new AdminBootstrap(database, users, hasher);
    }

    @Test
    void adminSurvivesRestartAndIsNotCreatedTwice() {
        assertEquals(Outcome.CREATED,
                startServer().ensureInitialAdmin(new AdminCredentials("admin", "parola-secreta")));

        Database reopened = new Database(database.url());
        new SchemaInitializer(reopened).ensureSchema();
        JdbcUserDao reopenedUsers = new JdbcUserDao(reopened);
        Outcome second = new AdminBootstrap(reopened, reopenedUsers, hasher)
                .ensureInitialAdmin(new AdminCredentials("admin", "parola-secreta"));

        assertEquals(Outcome.ADMIN_EXISTS, second);
        var all = reopened.inTransaction(reopenedUsers::findAll);
        assertEquals(1, all.size());
        assertEquals(Role.ADMIN, all.get(0).role());
        assertTrue(hasher.verify("parola-secreta", all.get(0).passwordHash()));
    }

    @Test
    void takenNameByNonAdminLeavesDatabaseUnchanged() {
        database.inTransaction(() -> users.insert(User.newUser("ion", hasher.hash("parola-operator"), Role.OPERATOR)));

        assertThrows(BootstrapException.class,
                () -> startServer().ensureInitialAdmin(new AdminCredentials("ion", "alta-parola-1")));

        var all = database.inTransaction(users::findAll);
        assertEquals(1, all.size());
        assertEquals(Role.OPERATOR, all.get(0).role());
    }

    @Test
    void noParametersLeaveDatabaseEmpty() {
        assertEquals(Outcome.NO_PARAMETERS, startServer().ensureInitialAdmin(AdminCredentials.none()));

        assertTrue(database.inTransaction(users::findAll).isEmpty());
    }
}