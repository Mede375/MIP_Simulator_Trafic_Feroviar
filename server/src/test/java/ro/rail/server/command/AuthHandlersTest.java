package ro.rail.server.command;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.net.InetAddress;
import java.net.Socket;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import ro.rail.common.model.Role;
import ro.rail.common.model.User;
import ro.rail.common.protocol.ErrorCode;
import ro.rail.common.protocol.MessageIO;
import ro.rail.common.protocol.Operation;
import ro.rail.common.protocol.Request;
import ro.rail.common.protocol.Response;
import ro.rail.server.auth.AuthService;
import ro.rail.server.auth.AuthorizationService;
import ro.rail.server.auth.InMemoryUserDao;
import ro.rail.server.auth.PasswordHasher;
import ro.rail.server.auth.Session;
import ro.rail.server.auth.SessionManager;
import ro.rail.server.net.ClientConnection;
import ro.rail.server.net.RailServer;

/** LOGIN, LOGOUT și verificarea permisiunilor în dispatcher, cu utilizatori în memorie. */
class AuthHandlersTest {

    private InMemoryUserDao users;
    private SessionManager sessions;
    private AuthService auth;
    private CommandDispatcher dispatcher;
    private ClientConnection connection;
    private final AtomicInteger delayCalls = new AtomicInteger();
    private final AtomicReference<Session> sessionSeenByHandler = new AtomicReference<>();

    @BeforeEach
    void setUp() {
        users = new InMemoryUserDao();
        sessions = new SessionManager();
        auth = new AuthService(InMemoryUserDao.transactor(), users, new PasswordHasher(1000), sessions);
        users.insert(User.newUser("admin", auth.hashPassword("Admin#2026"), Role.ADMIN));
        users.insert(User.newUser("operator1", auth.hashPassword("Operator#1"), Role.OPERATOR));
        users.insert(User.newUser("vizitator", auth.hashPassword("Viewer#1"), Role.VIEWER));
        User retired = users.insert(User.newUser("fost", auth.hashPassword("Veche#1"), Role.OPERATOR));
        users.setActive(retired.id(), false);

        AuthorizationService authz = new AuthorizationService();
        dispatcher = new CommandDispatcher(sessions, authz);
        AuthHandlers.register(dispatcher, auth, authz);
        dispatcher.register(Operation.LIST_STATIONS, (r, c) -> new JsonObject());
        dispatcher.register(Operation.CREATE_USER, (r, c) -> new JsonObject());
        dispatcher.register(Operation.ADD_DELAY, (r, c) -> {
            delayCalls.incrementAndGet();
            sessionSeenByHandler.set(CommandDispatcher.sessionOf(c));
            return new JsonObject();
        });
        connection = new ClientConnection(1, "127.0.0.1:1000");
    }

    private Response send(Operation op, String token, JsonObject params) {
        return dispatcher.process(new Request(1, op, token, params), connection);
    }

    private Response send(Operation op, String token) {
        return send(op, token, null);
    }

    private Response login(String username, String password) {
        JsonObject p = new JsonObject();
        p.addProperty("username", username);
        p.addProperty("password", password);
        return send(Operation.LOGIN, null, p);
    }

    private String tokenOf(Response login) {
        assertTrue(login.isOk(), String.valueOf(login.message()));
        return login.data().get("token").getAsString();
    }

    @Test
    void loginReturnsTokenRoleAndThePermissionsOfTheRole() {
        Response r = login("vizitator", "Viewer#1");

        assertTrue(r.isOk());
        assertEquals("vizitator", r.data().get("username").getAsString());
        assertEquals("VIEWER", r.data().get("role").getAsString());
        Set<String> permissions = new HashSet<>();
        for (JsonElement e : r.data().getAsJsonArray("permissions")) {
            permissions.add(e.getAsString());
        }
        assertEquals(Set.of("VIEW_NETWORK", "GENERATE_REPORTS"), permissions);
        assertTrue(sessions.isValid(r.data().get("token").getAsString()));
    }

    @Test
    void responsesNeverContainThePasswordOrItsHash() {
        Response r = login("admin", "Admin#2026");

        assertFalse(r.toJson().contains("Admin#2026"));
        assertFalse(r.toJson().contains("pbkdf2"));
    }

    @Test
    void wrongCredentialsAreAuthRequiredAndMissingFieldsAreValidation() {
        assertEquals(ErrorCode.AUTH_REQUIRED, login("admin", "gresita").code());
        assertEquals(ErrorCode.AUTH_REQUIRED, login("nu_exista", "x").code());
        assertEquals(ErrorCode.FORBIDDEN, login("fost", "Veche#1").code());
        assertEquals(ErrorCode.VALIDATION, send(Operation.LOGIN, null, new JsonObject()).code());
        assertEquals(0, sessions.activeCount());
    }

    @Test
    void requestsWithoutAKnownTokenAreAuthRequired() {
        assertEquals(ErrorCode.AUTH_REQUIRED, send(Operation.LIST_STATIONS, null).code());
        assertEquals(ErrorCode.AUTH_REQUIRED, send(Operation.LIST_STATIONS, "").code());
        assertEquals(ErrorCode.AUTH_REQUIRED, send(Operation.LIST_STATIONS, "inventat").code());
    }

    @Test
    void viewerIsForbiddenToEnterDelaysAndTheHandlerDoesNotRun() {
        String token = tokenOf(login("vizitator", "Viewer#1"));

        assertTrue(send(Operation.LIST_STATIONS, token).isOk());
        Response r = send(Operation.ADD_DELAY, token);

        assertEquals(ErrorCode.FORBIDDEN, r.code());
        assertEquals(0, delayCalls.get());
    }

    @Test
    void operatorMayEnterDelaysAndTheHandlerSeesThatSessionOnlyDuringTheCall() {
        String token = tokenOf(login("operator1", "Operator#1"));

        Response r = send(Operation.ADD_DELAY, token);

        assertTrue(r.isOk());
        assertEquals("operator1", sessionSeenByHandler.get().username());
        assertEquals(Role.OPERATOR, sessionSeenByHandler.get().role());
        assertNull(CommandDispatcher.sessionOf(connection), "sesiunea nu rămâne pe conexiune după cerere");
        assertEquals(ErrorCode.FORBIDDEN, send(Operation.CREATE_USER, token).code());
    }

    @Test
    void adminMayManageUsers() {
        String token = tokenOf(login("admin", "Admin#2026"));

        assertTrue(send(Operation.CREATE_USER, token).isOk());
    }

    @Test
    void logoutEndsTheSessionSoTheTokenStopsWorking() {
        String token = tokenOf(login("admin", "Admin#2026"));
        assertTrue(send(Operation.LIST_STATIONS, token).isOk());

        assertTrue(send(Operation.LOGOUT, token).isOk());

        assertEquals(ErrorCode.AUTH_REQUIRED, send(Operation.LIST_STATIONS, token).code());
        assertNull(connection.attribute(CommandDispatcher.TOKEN_ATTRIBUTE));
    }

    @Test
    void disconnectEndsTheSessionWithoutLogout() {
        String token = tokenOf(login("admin", "Admin#2026"));

        dispatcher.onDisconnect(connection);

        assertFalse(sessions.isValid(token));
    }

    @Test
    void secondLoginOnTheSameConnectionEndsTheOldSession() {
        String first = tokenOf(login("admin", "Admin#2026"));
        String second = tokenOf(login("operator1", "Operator#1"));

        assertFalse(sessions.isValid(first));
        assertTrue(sessions.isValid(second));
        dispatcher.onDisconnect(connection);
        assertFalse(sessions.isValid(second));
    }

    @Test
    void failedSecondLoginKeepsTheOldSession() {
        String first = tokenOf(login("admin", "Admin#2026"));

        assertEquals(ErrorCode.AUTH_REQUIRED, login("admin", "gresita").code());

        assertTrue(sessions.isValid(first));
    }

    @Test
    void endingTheSessionsOfAUserTakesEffectOnTheNextRequest() {
        Response r = login("operator1", "Operator#1");
        String token = tokenOf(r);
        long userId = sessions.find(token).orElseThrow().userId();

        sessions.invalidateUser(userId);

        assertEquals(ErrorCode.AUTH_REQUIRED, send(Operation.ADD_DELAY, token).code());
    }

    @Test
    void withAuthorizationEnabledASessionSourceThatCannotFindSessionsMeansAuthRequired() {
        SessionValidator onlyIsValid = new SessionValidator() {
            @Override
            public boolean isValid(String token) {
                return true;
            }

            @Override
            public void invalidate(String token) {
            }
        };
        CommandDispatcher strict = new CommandDispatcher(onlyIsValid, new AuthorizationService());
        strict.register(Operation.LIST_STATIONS, (r, c) -> new JsonObject());

        Response r = strict.process(new Request(1, Operation.LIST_STATIONS, "orice", null), connection);

        assertEquals(ErrorCode.AUTH_REQUIRED, r.code());
    }

    @Test
    void loginAndLogoutAreNoLongerMissingHandlers() {
        assertFalse(dispatcher.unregisteredOperations().contains(Operation.LOGIN));
        assertFalse(dispatcher.unregisteredOperations().contains(Operation.LOGOUT));
    }

    @Test
    void fullFlowOverARealSocket() throws Exception {
        try (RailServer server = new RailServer(0, 8, 0, dispatcher)) {
            server.start();
            try (Socket socket = new Socket(InetAddress.getLoopbackAddress(), server.port())) {
                socket.setSoTimeout(5000);
                MessageIO io = new MessageIO(socket.getInputStream(), socket.getOutputStream());

                io.send(new Request(1, Operation.LIST_STATIONS, null, null));
                assertEquals(ErrorCode.AUTH_REQUIRED, io.receiveResponse().code());

                JsonObject p = new JsonObject();
                p.addProperty("username", "vizitator");
                p.addProperty("password", "Viewer#1");
                io.send(new Request(2, Operation.LOGIN, null, p));
                Response login = io.receiveResponse();
                String token = login.data().get("token").getAsString();
                JsonArray permissions = login.data().getAsJsonArray("permissions");
                assertEquals(2, permissions.size());

                io.send(new Request(3, Operation.LIST_STATIONS, token, null));
                assertTrue(io.receiveResponse().isOk());
                io.send(new Request(4, Operation.ADD_DELAY, token, null));
                assertEquals(ErrorCode.FORBIDDEN, io.receiveResponse().code());

                io.send(new Request(5, Operation.LOGOUT, token, null));
                assertTrue(io.receiveResponse().isOk());
                io.send(new Request(6, Operation.LIST_STATIONS, token, null));
                assertEquals(ErrorCode.AUTH_REQUIRED, io.receiveResponse().code());
            }
        }
        assertEquals(0, sessions.activeCount());
    }

    @Test
    void closingTheSocketWithoutLogoutEndsTheSession() throws Exception {
        try (RailServer server = new RailServer(0, 8, 0, dispatcher)) {
            server.start();
            Socket socket = new Socket(InetAddress.getLoopbackAddress(), server.port());
            socket.setSoTimeout(5000);
            MessageIO io = new MessageIO(socket.getInputStream(), socket.getOutputStream());
            JsonObject p = new JsonObject();
            p.addProperty("username", "admin");
            p.addProperty("password", "Admin#2026");
            io.send(new Request(1, Operation.LOGIN, null, p));
            assertTrue(io.receiveResponse().isOk());
            assertEquals(1, sessions.activeCount());

            socket.close();

            assertTrue(waitFor(() -> sessions.activeCount() == 0), "sesiunea trebuie încheiată la deconectare");
        }
    }

    private static boolean waitFor(BooleanSupplier condition) throws InterruptedException {
        long end = System.currentTimeMillis() + 5000;
        while (System.currentTimeMillis() < end) {
            if (condition.getAsBoolean()) {
                return true;
            }
            Thread.sleep(10);
        }
        return condition.getAsBoolean();
    }
}