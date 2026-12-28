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
import ro.rail.common.protocol.ErrorCode;
import ro.rail.server.command.CommandException;
import ro.rail.server.dao.JdbcUserDao;
import ro.rail.server.dao.UserDao;
import ro.rail.server.db.Database;
import ro.rail.server.db.SchemaInitializer;

/** Autentificarea față de utilizatori salvați într-o bază SQLite reală (hash-ul trece prin coloana password_hash). */
class AuthServiceDatabaseTest {

    @TempDir
    Path dir;

    private Database db;
    private UserDao users;
    private SessionManager sessions;
    private AuthService auth;

    @BeforeEach
    void setUp() {
        db = new Database("jdbc:sqlite:" + dir.resolve("rail.db"));
        new SchemaInitializer(db).ensureSchema();
        users = new JdbcUserDao(db);
        sessions = new SessionManager();
        auth = new AuthService(db, users, new PasswordHasher(1000), sessions);
        db.inTransaction(() -> {
            users.insert(User.newUser("admin", auth.hashPassword("Admin#2026"), Role.ADMIN));
            User retired = users.insert(User.newUser("fost", auth.hashPassword("Veche#1"), Role.OPERATOR));
            users.setActive(retired.id(), false);
            return null;
        });
    }

    @Test
    void loginWorksAgainstTheStoredHash() {
        Session s = auth.login("admin", "Admin#2026");

        assertEquals(Role.ADMIN, s.role());
        assertTrue(sessions.isValid(s.token()));
    }

    @Test
    void storedPasswordIsAHashNotThePlainText() {
        String stored = db.inTransaction(() -> users.findByUsername("admin").orElseThrow().passwordHash());

        assertTrue(stored.startsWith("pbkdf2$"));
        assertTrue(!stored.contains("Admin#2026"));
    }

    @Test
    void wrongPasswordAndDeactivatedAccountAreRefused() {
        assertEquals(ErrorCode.AUTH_REQUIRED,
                assertThrows(CommandException.class, () -> auth.login("admin", "gresita")).code());
        assertEquals(ErrorCode.FORBIDDEN,
                assertThrows(CommandException.class, () -> auth.login("fost", "Veche#1")).code());
        assertEquals(0, sessions.activeCount());
    }
}