package ro.rail.server.command;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonObject;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import ro.rail.common.model.Role;
import ro.rail.common.model.User;
import ro.rail.common.protocol.ErrorCode;
import ro.rail.common.protocol.Operation;
import ro.rail.common.protocol.Request;
import ro.rail.common.protocol.Response;
import ro.rail.server.auth.AuthService;
import ro.rail.server.auth.AuthorizationService;
import ro.rail.server.auth.InMemoryUserDao;
import ro.rail.server.auth.PasswordHasher;
import ro.rail.server.auth.SessionManager;
import ro.rail.server.auth.UserService;
import ro.rail.server.net.ClientConnection;

/** LIST/CREATE/UPDATE_USER prin dispecer: doar ADMIN, validări, protecții, sesiuni și autentificare. */
class UserHandlersTest {

    private InMemoryUserDao userDao;
    private SessionManager sessions;
    private CommandDispatcher dispatcher;
    private ClientConnection connection;
    private String adminToken;
    private String operatorToken;
    private String viewerToken;
    private long adminId;
    private long admin2Id;
    private long operatorId;

    @BeforeEach
    void setUp() {
        userDao = new InMemoryUserDao();
        sessions = new SessionManager();
        PasswordHasher hasher = new PasswordHasher(1000);
        AuthService auth = new AuthService(InMemoryUserDao.transactor(), userDao, hasher, sessions);
        adminId = userDao.insert(User.newUser("admin1", auth.hashPassword("Admin#123"), Role.ADMIN)).id();
        admin2Id = userDao.insert(User.newUser("admin2", auth.hashPassword("Admin#456"), Role.ADMIN)).id();
        operatorId = userDao.insert(User.newUser("operator1", auth.hashPassword("Operator#1"), Role.OPERATOR)).id();
        userDao.insert(User.newUser("vizitator", auth.hashPassword("Viewer#1"), Role.VIEWER));
        UserService userService = new UserService(InMemoryUserDao.transactor(), userDao, hasher, sessions);

        AuthorizationService authz = new AuthorizationService();
        dispatcher = new CommandDispatcher(sessions, authz);
        AuthHandlers.register(dispatcher, auth, authz);
        UserHandlers.register(dispatcher, userService);
        connection = new ClientConnection(1, "127.0.0.1:1");
        adminToken = login("admin1", "Admin#123");
        operatorToken = login("operator1", "Operator#1");
        viewerToken = login("vizitator", "Viewer#1");
    }

    private Response tryLogin(String user, String password) {
        JsonObject p = new JsonObject();
        p.addProperty("username", user);
        p.addProperty("password", password);
        return dispatcher.process(new Request(1, Operation.LOGIN, null, p), new ClientConnection(9, "x"));
    }

    private String login(String user, String password) {
        return tryLogin(user, password).data().get("token").getAsString();
    }

    private Response send(Operation op, String token, JsonObject params) {
        return dispatcher.process(new Request(5, op, token, params), connection);
    }

    private static JsonObject create(String username, String password, String role) {
        JsonObject p = new JsonObject();
        if (username != null) {
            p.addProperty("username", username);
        }
        if (password != null) {
            p.addProperty("password", password);
        }
        if (role != null) {
            p.addProperty("role", role);
        }
        return p;
    }

    private static JsonObject update(long id, String role, Object active, String password) {
        JsonObject p = new JsonObject();
        p.addProperty("id", id);
        if (role != null) {
            p.addProperty("role", role);
        }
        if (active instanceof Boolean b) {
            p.addProperty("active", b);
        } else if (active instanceof String s) {
            p.addProperty("active", s);
        }
        if (password != null) {
            p.addProperty("password", password);
        }
        return p;
    }

    // ---- doar ADMIN ---------------------------------------------------------------------------

    @Test
    void onlyAnAdminMayManageUsers() {
        for (String token : List.of(operatorToken, viewerToken)) {
            assertEquals(ErrorCode.FORBIDDEN, send(Operation.LIST_USERS, token, new JsonObject()).code());
            assertEquals(ErrorCode.FORBIDDEN, send(Operation.CREATE_USER, token, create("nou.user", "Parola#123", "VIEWER")).code());
            assertEquals(ErrorCode.FORBIDDEN, send(Operation.UPDATE_USER, token, update(operatorId, "ADMIN", null, null)).code());
        }
        assertEquals(ErrorCode.AUTH_REQUIRED, send(Operation.LIST_USERS, null, new JsonObject()).code());
        assertEquals(4, userDao.findAll().size());
        assertEquals(Role.OPERATOR, userDao.findById(operatorId).orElseThrow().role());
    }

    // ---- listare --------------------------------------------------------------------------------

    @Test
    void listShowsEveryUserWithoutThePasswordHash() {
        Response r = send(Operation.LIST_USERS, adminToken, new JsonObject());

        assertTrue(r.isOk(), String.valueOf(r.message()));
        assertEquals(4, r.data().get("count").getAsInt());
        JsonObject first = r.data().getAsJsonArray("users").get(0).getAsJsonObject();
        assertEquals("admin1", first.get("username").getAsString());
        assertEquals("ADMIN", first.get("role").getAsString());
        assertTrue(first.get("active").getAsBoolean());
        assertFalse(r.data().toString().contains("pbkdf2"));
        assertFalse(r.data().toString().toLowerCase().contains("password"));
    }

    // ---- creare ---------------------------------------------------------------------------------

    @Test
    void anAdminCreatesAnAccountThatCanLogIn() {
        Response r = send(Operation.CREATE_USER, adminToken, create("  dispecer.1 ", "Parola#123", "operator"));

        assertTrue(r.isOk(), String.valueOf(r.message()));
        assertEquals("dispecer.1", r.data().get("username").getAsString());
        assertEquals("OPERATOR", r.data().get("role").getAsString());
        assertTrue(r.data().get("active").getAsBoolean());
        assertFalse(r.data().toString().contains("pbkdf2"));
        User stored = userDao.findByUsername("dispecer.1").orElseThrow();
        assertFalse(stored.passwordHash().contains("Parola#123")); // doar hash
        assertTrue(tryLogin("dispecer.1", "Parola#123").isOk());
    }

    @Test
    void invalidAccountDataIsRejected() {
        assertEquals(ErrorCode.VALIDATION, send(Operation.CREATE_USER, adminToken, create(null, "Parola#123", "VIEWER")).code());
        assertEquals(ErrorCode.VALIDATION, send(Operation.CREATE_USER, adminToken, create("ab", "Parola#123", "VIEWER")).code());
        assertEquals(ErrorCode.VALIDATION, send(Operation.CREATE_USER, adminToken, create("nume cu spatii", "Parola#123", "VIEWER")).code());
        assertEquals(ErrorCode.VALIDATION, send(Operation.CREATE_USER, adminToken, create("x".repeat(33), "Parola#123", "VIEWER")).code());
        assertEquals(ErrorCode.VALIDATION, send(Operation.CREATE_USER, adminToken, create("nou.user", null, "VIEWER")).code());
        assertEquals(ErrorCode.VALIDATION, send(Operation.CREATE_USER, adminToken, create("nou.user", "scurta", "VIEWER")).code());
        assertEquals(ErrorCode.VALIDATION, send(Operation.CREATE_USER, adminToken, create("nou.user", "Parola#123", null)).code());
        assertEquals(ErrorCode.VALIDATION, send(Operation.CREATE_USER, adminToken, create("nou.user", "Parola#123", "SEF")).code());
        assertEquals(4, userDao.findAll().size());
    }

    @Test
    void aDuplicateUsernameIsRejectedIgnoringCase() {
        assertEquals(ErrorCode.VALIDATION, send(Operation.CREATE_USER, adminToken, create("operator1", "Parola#123", "VIEWER")).code());
        assertEquals(ErrorCode.VALIDATION, send(Operation.CREATE_USER, adminToken, create("OPERATOR1", "Parola#123", "VIEWER")).code());
        assertEquals(4, userDao.findAll().size());
    }

    // ---- rol, dezactivare, parolă ---------------------------------------------------------------

    @Test
    void changingTheRoleTakesEffectAndEndsTheUsersSessions() {
        Response r = send(Operation.UPDATE_USER, adminToken, update(operatorId, "viewer", null, null));

        assertTrue(r.isOk(), String.valueOf(r.message()));
        assertEquals("VIEWER", r.data().get("role").getAsString());
        assertEquals(Role.VIEWER, userDao.findById(operatorId).orElseThrow().role());
        // sesiunea veche (cu rolul vechi) nu mai e validă
        assertEquals(ErrorCode.AUTH_REQUIRED, send(Operation.LIST_STATIONS, operatorToken, new JsonObject()).code());
        assertTrue(tryLogin("operator1", "Operator#1").isOk());
    }

    @Test
    void aDeactivatedUserCannotLogInAndIsLoggedOut() {
        Response r = send(Operation.UPDATE_USER, adminToken, update(operatorId, null, false, null));

        assertTrue(r.isOk(), String.valueOf(r.message()));
        assertFalse(r.data().get("active").getAsBoolean());
        assertEquals(ErrorCode.AUTH_REQUIRED, send(Operation.LIST_STATIONS, operatorToken, new JsonObject()).code());
        assertEquals(ErrorCode.FORBIDDEN, tryLogin("operator1", "Operator#1").code());
        // contul rămâne în baza de date (nu se șterge)
        assertTrue(userDao.findById(operatorId).isPresent());
    }

    @Test
    void aDeactivatedUserCanBeReactivated() {
        send(Operation.UPDATE_USER, adminToken, update(operatorId, null, false, null));

        Response r = send(Operation.UPDATE_USER, adminToken, update(operatorId, null, true, null));

        assertTrue(r.isOk(), String.valueOf(r.message()));
        assertTrue(tryLogin("operator1", "Operator#1").isOk());
    }

    @Test
    void thePasswordCanBeResetAndTheOldOneStopsWorking() {
        Response r = send(Operation.UPDATE_USER, adminToken, update(operatorId, null, null, "ParolaNoua#9"));

        assertTrue(r.isOk(), String.valueOf(r.message()));
        assertFalse(r.data().toString().contains("pbkdf2"));
        assertEquals(ErrorCode.AUTH_REQUIRED, tryLogin("operator1", "Operator#1").code());
        assertTrue(tryLogin("operator1", "ParolaNoua#9").isOk());
        assertEquals(ErrorCode.AUTH_REQUIRED, send(Operation.LIST_STATIONS, operatorToken, new JsonObject()).code());
    }

    @Test
    void updateRejectsBadInput() {
        assertEquals(ErrorCode.VALIDATION, send(Operation.UPDATE_USER, adminToken, update(operatorId, null, null, null)).code());
        assertEquals(ErrorCode.VALIDATION, send(Operation.UPDATE_USER, adminToken, update(operatorId, "SEF", null, null)).code());
        assertEquals(ErrorCode.VALIDATION, send(Operation.UPDATE_USER, adminToken, update(operatorId, null, "nu", null)).code());
        assertEquals(ErrorCode.VALIDATION, send(Operation.UPDATE_USER, adminToken, update(operatorId, null, null, "scurta")).code());
        assertEquals(ErrorCode.VALIDATION, send(Operation.UPDATE_USER, adminToken, new JsonObject()).code());
        assertEquals(ErrorCode.NOT_FOUND, send(Operation.UPDATE_USER, adminToken, update(9999, "VIEWER", null, null)).code());
        assertEquals(Role.OPERATOR, userDao.findById(operatorId).orElseThrow().role());
        assertTrue(userDao.findById(operatorId).orElseThrow().active());
    }

    // ---- protecții -------------------------------------------------------------------------------

    @Test
    void anAdminCannotDeactivateOrDemoteThemselves() {
        assertEquals(ErrorCode.VALIDATION, send(Operation.UPDATE_USER, adminToken, update(adminId, null, false, null)).code());
        assertEquals(ErrorCode.VALIDATION, send(Operation.UPDATE_USER, adminToken, update(adminId, "VIEWER", null, null)).code());

        assertEquals(Role.ADMIN, userDao.findById(adminId).orElseThrow().role());
        assertTrue(userDao.findById(adminId).orElseThrow().active());
        assertTrue(send(Operation.LIST_USERS, adminToken, new JsonObject()).isOk()); // sesiunea rămâne
    }

    @Test
    void anAdminMayChangeTheirOwnPasswordAndStaysLoggedIn() {
        Response r = send(Operation.UPDATE_USER, adminToken, update(adminId, null, null, "AdminNou#123"));

        assertTrue(r.isOk(), String.valueOf(r.message()));
        assertTrue(send(Operation.LIST_USERS, adminToken, new JsonObject()).isOk());
        assertTrue(tryLogin("admin1", "AdminNou#123").isOk());
    }

    @Test
    void anAdminCanDeactivateAnotherAdminButNotThemselvesWhenTheyAreTheLastOne() {
        // admin1 îl dezactivează pe admin2: există încă un administrator activ (admin1)
        assertTrue(send(Operation.UPDATE_USER, adminToken, update(admin2Id, null, false, null)).isOk());

        // admin1 e acum singurul administrator activ și nu se poate dezactiva
        assertEquals(ErrorCode.VALIDATION, send(Operation.UPDATE_USER, adminToken, update(adminId, null, false, null)).code());
        assertTrue(userDao.findById(adminId).orElseThrow().active());
        assertEquals(ErrorCode.FORBIDDEN, tryLogin("admin2", "Admin#456").code());
    }

    @Test
    void thereIsNoOperationToDeleteUsers() {
        assertTrue(Arrays.stream(Operation.values()).noneMatch(o -> o.name().contains("DELETE_USER")));
    }
}