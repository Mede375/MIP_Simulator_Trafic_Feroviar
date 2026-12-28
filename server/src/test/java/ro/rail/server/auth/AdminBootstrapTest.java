package ro.rail.server.auth;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import ro.rail.common.model.Role;
import ro.rail.common.model.User;
import ro.rail.server.auth.AdminBootstrap.BootstrapException;
import ro.rail.server.auth.AdminBootstrap.Outcome;

class AdminBootstrapTest {

    private InMemoryUserDao users;
    private PasswordHasher hasher;
    private AdminBootstrap bootstrap;

    @BeforeEach
    void setUp() {
        users = new InMemoryUserDao();
        hasher = new PasswordHasher(1000);
        bootstrap = new AdminBootstrap(InMemoryUserDao.transactor(), users, hasher);
    }

    @Test
    void createsActiveAdminWithPbkdf2HashOnFirstStart() {
        Outcome outcome = bootstrap.ensureInitialAdmin(new AdminCredentials("admin", "parola-secreta"));

        assertEquals(Outcome.CREATED, outcome);
        User admin = users.findByUsername("admin").orElseThrow();
        assertEquals(Role.ADMIN, admin.role());
        assertTrue(admin.active());
        assertTrue(admin.passwordHash().startsWith("pbkdf2$"));
        assertFalse(admin.passwordHash().contains("parola-secreta"));
        assertTrue(hasher.verify("parola-secreta", admin.passwordHash()));
    }

    @Test
    void createdAdminCanLogIn() {
        bootstrap.ensureInitialAdmin(new AdminCredentials("admin", "parola-secreta"));
        AuthService auth = new AuthService(InMemoryUserDao.transactor(), users, hasher, new SessionManager());

        Session session = auth.login("admin", "parola-secreta");

        assertEquals(Role.ADMIN, session.role());
    }

    @Test
    void secondStartDoesNotCreateAnotherAdmin() {
        bootstrap.ensureInitialAdmin(new AdminCredentials("admin", "parola-secreta"));
        String hashBefore = users.findByUsername("admin").orElseThrow().passwordHash();

        Outcome outcome = bootstrap.ensureInitialAdmin(new AdminCredentials("alt-admin", "alta-parola-1"));

        assertEquals(Outcome.ADMIN_EXISTS, outcome);
        assertEquals(1, users.findAll().size());
        assertEquals(hashBefore, users.findByUsername("admin").orElseThrow().passwordHash());
    }

    @Test
    void sameParametersOnSecondStartChangeNothing() {
        AdminCredentials creds = new AdminCredentials("admin", "parola-secreta");
        bootstrap.ensureInitialAdmin(creds);
        String hashBefore = users.findByUsername("admin").orElseThrow().passwordHash();

        assertEquals(Outcome.ADMIN_EXISTS, bootstrap.ensureInitialAdmin(creds));

        assertEquals(hashBefore, users.findByUsername("admin").orElseThrow().passwordHash());
    }

    @Test
    void missingParametersLeaveExistingUsersUntouched() {
        bootstrap.ensureInitialAdmin(new AdminCredentials("admin", "parola-secreta"));
        users.insert(User.newUser("operator1", hasher.hash("parola-operator"), Role.OPERATOR));
        var before = users.findAll();

        Outcome outcome = bootstrap.ensureInitialAdmin(AdminCredentials.none());

        assertEquals(Outcome.NO_PARAMETERS, outcome);
        assertEquals(before, users.findAll());
    }

    @Test
    void missingParametersOnEmptyDatabaseCreateNothing() {
        assertEquals(Outcome.NO_PARAMETERS, bootstrap.ensureInitialAdmin(AdminCredentials.none()));
        assertTrue(users.findAll().isEmpty());
    }

    @Test
    void onlyUsernameOrOnlyPasswordIsRejected() {
        assertThrows(BootstrapException.class,
                () -> bootstrap.ensureInitialAdmin(new AdminCredentials("admin", null)));
        assertThrows(BootstrapException.class,
                () -> bootstrap.ensureInitialAdmin(new AdminCredentials(null, "parola-secreta")));
        assertTrue(users.findAll().isEmpty());
    }

    @Test
    void shortPasswordIsRejected() {
        assertThrows(BootstrapException.class,
                () -> bootstrap.ensureInitialAdmin(new AdminCredentials("admin", "scurta")));
        assertTrue(users.findAll().isEmpty());
    }

    @Test
    void usernameTakenByNonAdminIsNotPromoted() {
        User operator = users.insert(User.newUser("ion", hasher.hash("parola-operator"), Role.OPERATOR));

        assertThrows(BootstrapException.class,
                () -> bootstrap.ensureInitialAdmin(new AdminCredentials("ion", "alta-parola-1")));

        assertEquals(operator, users.findByUsername("ion").orElseThrow());
        assertEquals(1, users.findAll().size());
    }

    @Test
    void existingAdminWinsEvenIfNewNameIsTakenByNonAdmin() {
        users.insert(User.newUser("sef", hasher.hash("parola-admin-1"), Role.ADMIN));
        users.insert(User.newUser("ion", hasher.hash("parola-operator"), Role.OPERATOR));

        assertEquals(Outcome.ADMIN_EXISTS,
                bootstrap.ensureInitialAdmin(new AdminCredentials("ion", "alta-parola-1")));
        assertEquals(Role.OPERATOR, users.findByUsername("ion").orElseThrow().role());
    }

    @Test
    void usernameIsTrimmed() {
        bootstrap.ensureInitialAdmin(new AdminCredentials("  admin  ", "parola-secreta"));

        assertTrue(users.findByUsername("admin").isPresent());
    }

    @Test
    void inactiveAdminCountsAsExistingAdmin() {
        User a = users.insert(User.newUser("sef", hasher.hash("parola-admin-1"), Role.ADMIN));
        users.setActive(a.id(), false);

        assertEquals(Outcome.ADMIN_EXISTS,
                bootstrap.ensureInitialAdmin(new AdminCredentials("nou", "parola-secreta")));
        assertEquals(1, users.findAll().size());
    }

    // ---- AdminCredentials ----

    @Test
    void parsesEqualsAndSeparateArgumentForms() {
        AdminCredentials c1 = AdminCredentials.fromArgs(
                new String[] {"--admin-user=root", "--admin-password=parola-secreta"}, Map.of());
        AdminCredentials c2 = AdminCredentials.fromArgs(
                new String[] {"--admin-user", "root", "--admin-password", "parola-secreta"}, Map.of());

        assertEquals(new AdminCredentials("root", "parola-secreta"), c1);
        assertEquals(c1, c2);
    }

    @Test
    void ignoresUnrelatedArguments() {
        AdminCredentials c = AdminCredentials.fromArgs(
                new String[] {"--init", "--port=5000", "--admin-user=root", "--admin-password=parola-secreta"},
                Map.of());

        assertEquals(new AdminCredentials("root", "parola-secreta"), c);
    }

    @Test
    void fallsBackToEnvironmentAndArgumentsWin() {
        Map<String, String> env = Map.of(
                AdminCredentials.ENV_USER, "din-env", AdminCredentials.ENV_PASSWORD, "parola-din-env");

        assertEquals(new AdminCredentials("din-env", "parola-din-env"),
                AdminCredentials.fromArgs(new String[0], env));
        assertEquals(new AdminCredentials("din-arg", "parola-din-env"),
                AdminCredentials.fromArgs(new String[] {"--admin-user=din-arg"}, env));
    }

    @Test
    void noArgumentsNoEnvironmentMeansAbsent() {
        assertTrue(AdminCredentials.fromArgs(new String[0], Map.of()).isAbsent());
        assertTrue(AdminCredentials.fromArgs(null, null).isAbsent());
        assertTrue(AdminCredentials.fromArgs(new String[] {"--admin-user="}, Map.of()).isAbsent());
    }

    @Test
    void toStringNeverShowsThePassword() {
        String text = new AdminCredentials("admin", "parola-secreta").toString();

        assertFalse(text.contains("parola-secreta"));
        assertTrue(text.contains("admin"));
    }
}