package ro.rail.server.auth;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import ro.rail.common.model.Role;
import ro.rail.common.model.User;
import ro.rail.common.protocol.ErrorCode;
import ro.rail.server.command.CommandException;

class AuthServiceTest {

    private InMemoryUserDao users;
    private SessionManager sessions;
    private AuthService auth;

    @BeforeEach
    void setUp() {
        users = new InMemoryUserDao();
        sessions = new SessionManager();
        auth = new AuthService(InMemoryUserDao.transactor(), users, new PasswordHasher(1000), sessions);
        users.insert(User.newUser("admin", auth.hashPassword("Admin#2026"), Role.ADMIN));
        users.insert(User.newUser("operator1", auth.hashPassword("Operator#1"), Role.OPERATOR));
        User retired = users.insert(User.newUser("fost_angajat", auth.hashPassword("Veche#1"), Role.OPERATOR));
        users.setActive(retired.id(), false);
    }

    private CommandException loginFails(String username, String password) {
        return assertThrows(CommandException.class, () -> auth.login(username, password));
    }

    @Test
    void correctCredentialsGiveASessionWithTheRoleOfTheUser() {
        Session s = auth.login("operator1", "Operator#1");

        assertEquals("operator1", s.username());
        assertEquals(Role.OPERATOR, s.role());
        assertTrue(sessions.isValid(s.token()));
    }

    @Test
    void usernameIsTrimmed() {
        assertEquals("admin", auth.login("  admin ", "Admin#2026").username());
    }

    @Test
    void wrongPasswordAndUnknownUserGiveTheSameAnswer() {
        CommandException wrongPassword = loginFails("admin", "gresita");
        CommandException unknownUser = loginFails("nu_exista", "Admin#2026");

        assertEquals(ErrorCode.AUTH_REQUIRED, wrongPassword.code());
        assertEquals(ErrorCode.AUTH_REQUIRED, unknownUser.code());
        assertEquals(wrongPassword.getMessage(), unknownUser.getMessage());
        assertEquals(0, sessions.activeCount(), "nicio sesiune nu se creează la eșec");
    }

    @Test
    void deactivatedUserCannotAuthenticateEvenWithTheRightPassword() {
        CommandException e = loginFails("fost_angajat", "Veche#1");

        assertEquals(ErrorCode.FORBIDDEN, e.code());
        assertEquals(0, sessions.activeCount());
    }

    @Test
    void deactivatedUserWithAWrongPasswordLearnsNothingAboutTheAccount() {
        CommandException e = loginFails("fost_angajat", "gresita");

        assertEquals(ErrorCode.AUTH_REQUIRED, e.code());
        assertEquals(AuthService.BAD_CREDENTIALS, e.getMessage());
    }

    @Test
    void missingUsernameOrPasswordIsAValidationError() {
        for (String[] pair : new String[][] {{null, "x"}, {"", "x"}, {"  ", "x"}, {"admin", null}, {"admin", ""}}) {
            assertEquals(ErrorCode.VALIDATION, loginFails(pair[0], pair[1]).code());
        }
    }

    @Test
    void passwordsAreStoredOnlyAsSaltedHashes() {
        String stored = users.findByUsername("admin").orElseThrow().passwordHash();

        assertTrue(stored.startsWith("pbkdf2$"));
        assertFalse(stored.contains("Admin#2026"));
        assertTrue(new PasswordHasher(1000).verify("Admin#2026", stored));
    }

    @Test
    void twoUsersWithTheSamePasswordGetDifferentHashes() {
        assertFalse(auth.hashPassword("la-fel").equals(auth.hashPassword("la-fel")));
    }

    @Test
    void logoutEndsTheSessionAndRepeatingItIsHarmless() {
        Session s = auth.login("admin", "Admin#2026");

        auth.logout(s.token());
        auth.logout(s.token());
        auth.logout(null);

        assertFalse(sessions.isValid(s.token()));
    }

    @Test
    void deactivatingAUserAndEndingHisSessionsClosesAccess() {
        Session s = auth.login("operator1", "Operator#1");
        long id = s.userId();

        users.setActive(id, false);
        assertEquals(1, sessions.invalidateUser(id));

        assertFalse(sessions.isValid(s.token()));
        assertEquals(ErrorCode.FORBIDDEN, loginFails("operator1", "Operator#1").code());
    }
}