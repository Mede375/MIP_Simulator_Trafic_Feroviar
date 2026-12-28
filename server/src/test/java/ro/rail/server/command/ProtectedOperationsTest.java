package ro.rail.server.command;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonObject;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.net.InetAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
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
import ro.rail.server.net.ClientConnection;
import ro.rail.server.net.RailServer;

/**
 * T15: fiecare operație protejată verifică permisiunea pe server. Tabelul de mai jos este scris de mână
 * (independent de {@code AuthorizationService}) și acoperă TOATE operațiile; un client care ocolește meniul
 * și trimite direct cereri primește FORBIDDEN, iar handlerul nu rulează.
 */
class ProtectedOperationsTest {

    private static final Set<Operation> VIEW = EnumSet.of(
            Operation.LIST_STATIONS, Operation.GET_STATION, Operation.LIST_TRAINS, Operation.GET_TRAIN, Operation.GET_ROUTE,
            Operation.GET_SCHEDULE, Operation.LIST_CONFLICTS, Operation.GET_OCCUPANCY);
    private static final Set<Operation> EDIT = EnumSet.of(
            Operation.CREATE_STATION, Operation.UPDATE_STATION, Operation.DELETE_STATION,
            Operation.CREATE_TRAIN, Operation.UPDATE_TRAIN, Operation.DELETE_TRAIN, Operation.ADVANCE_DAY);
    private static final Set<Operation> USERS = EnumSet.of(
            Operation.LIST_USERS, Operation.CREATE_USER, Operation.UPDATE_USER);
    private static final Set<Operation> DELAY = EnumSet.of(Operation.ADD_DELAY);
    private static final Set<Operation> REPORT = EnumSet.of(Operation.GENERATE_REPORT);
    private static final Set<Operation> OPEN = EnumSet.of(Operation.LOGIN, Operation.LOGOUT);

    private final Map<Role, Set<Operation>> allowed = new EnumMap<>(Role.class);
    private final AtomicInteger handlerRuns = new AtomicInteger();
    private SessionManager sessions;
    private CommandDispatcher dispatcher;
    private final Map<Role, String> tokens = new EnumMap<>(Role.class);

    @BeforeEach
    void setUp() {
        allowed.put(Role.ADMIN, union(VIEW, EDIT, USERS, DELAY, REPORT));
        allowed.put(Role.OPERATOR, union(VIEW, DELAY, REPORT));
        allowed.put(Role.VIEWER, union(VIEW, REPORT));

        InMemoryUserDao users = new InMemoryUserDao();
        sessions = new SessionManager();
        AuthService auth = new AuthService(InMemoryUserDao.transactor(), users, new PasswordHasher(1000), sessions);
        users.insert(User.newUser("admin", auth.hashPassword("Admin#2026"), Role.ADMIN));
        users.insert(User.newUser("operator1", auth.hashPassword("Operator#1"), Role.OPERATOR));
        users.insert(User.newUser("vizitator", auth.hashPassword("Viewer#1"), Role.VIEWER));

        AuthorizationService authz = new AuthorizationService();
        dispatcher = new CommandDispatcher(sessions, authz);
        AuthHandlers.register(dispatcher, auth, authz);
        for (Operation op : Operation.values()) {
            if (!OPEN.contains(op)) {
                dispatcher.register(op, (r, c) -> {
                    handlerRuns.incrementAndGet();
                    return new JsonObject();
                });
            }
        }
        tokens.put(Role.ADMIN, login("admin", "Admin#2026"));
        tokens.put(Role.OPERATOR, login("operator1", "Operator#1"));
        tokens.put(Role.VIEWER, login("vizitator", "Viewer#1"));
    }

    @SafeVarargs
    private static Set<Operation> union(Set<Operation>... sets) {
        Set<Operation> all = EnumSet.noneOf(Operation.class);
        for (Set<Operation> s : sets) {
            all.addAll(s);
        }
        return all;
    }

    private String login(String username, String password) {
        JsonObject p = new JsonObject();
        p.addProperty("username", username);
        p.addProperty("password", password);
        Response r = dispatcher.process(new Request(1, Operation.LOGIN, null, p),
                new ClientConnection(100, "127.0.0.1:" + username));
        assertTrue(r.isOk(), String.valueOf(r.message()));
        return r.data().get("token").getAsString();
    }

    private Response send(Operation op, String token) {
        return dispatcher.process(new Request(7, op, token, null), new ClientConnection(1, "127.0.0.1:1"));
    }

    @Test
    void theTableCoversEveryOperation() {
        Set<Operation> covered = union(VIEW, EDIT, USERS, DELAY, REPORT, OPEN);
        assertEquals(EnumSet.allOf(Operation.class), covered,
                "o operație nouă trebuie adăugată în tabelul de permisiuni al testului");
    }

    @Test
    void everyRoleCanDoExactlyWhatTheMatrixAllows() {
        for (Role role : Role.values()) {
            for (Operation op : Operation.values()) {
                if (OPEN.contains(op)) {
                    continue;
                }
                int before = handlerRuns.get();
                Response r = send(op, tokens.get(role));
                String what = role + " / " + op;
                if (allowed.get(role).contains(op)) {
                    assertTrue(r.isOk(), what + " ar fi trebuit permisă: " + r.message());
                    assertEquals(before + 1, handlerRuns.get(), what);
                } else {
                    assertEquals(ErrorCode.FORBIDDEN, r.code(), what);
                    assertEquals(before, handlerRuns.get(), what + ": handlerul nu are voie să ruleze");
                }
            }
        }
    }

    @Test
    void withoutATokenOrWithAWrongTokenEveryProtectedOperationIsAuthRequired() {
        for (Operation op : Operation.values()) {
            if (op == Operation.LOGIN) {
                continue;
            }
            assertEquals(ErrorCode.AUTH_REQUIRED, send(op, null).code(), "fără token: " + op);
            assertEquals(ErrorCode.AUTH_REQUIRED, send(op, "token-inventat").code(), "token fals: " + op);
        }
        assertEquals(0, handlerRuns.get());
    }

    @Test
    void anInvalidatedTokenStopsWorkingForEveryProtectedOperation() {
        String token = tokens.get(Role.ADMIN);
        sessions.invalidate(token);

        for (Operation op : Operation.values()) {
            if (op != Operation.LOGIN) {
                assertEquals(ErrorCode.AUTH_REQUIRED, send(op, token).code(), op.toString());
            }
        }
        assertEquals(0, handlerRuns.get());
    }

    @Test
    void forbiddenResponseDoesNotCloseTheSessionOrChangeIt() {
        String viewer = tokens.get(Role.VIEWER);

        assertEquals(ErrorCode.FORBIDDEN, send(Operation.CREATE_USER, viewer).code());

        assertTrue(send(Operation.LIST_STATIONS, viewer).isOk());
        assertTrue(sessions.isValid(viewer));
    }

    @Test
    void aClientThatBypassesTheMenuAndSendsRawJsonStillGetsForbidden() throws Exception {
        try (RailServer server = new RailServer(0, 8, 0, dispatcher)) {
            server.start();
            try (Socket socket = new Socket(InetAddress.getLoopbackAddress(), server.port())) {
                socket.setSoTimeout(5000);
                Writer out = new OutputStreamWriter(socket.getOutputStream(), StandardCharsets.UTF_8);
                BufferedReader in = new BufferedReader(
                        new InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8));

                out.write("{\"id\":1,\"op\":\"LOGIN\",\"params\":{\"username\":\"vizitator\","
                        + "\"password\":\"Viewer#1\"}}\n");
                out.flush();
                String loginLine = in.readLine();
                String token = com.google.gson.JsonParser.parseString(loginLine).getAsJsonObject()
                        .getAsJsonObject("data").get("token").getAsString();

                String[] forbidden = {"CREATE_STATION", "DELETE_TRAIN", "ADVANCE_DAY", "CREATE_USER",
                        "LIST_USERS", "ADD_DELAY"};
                int id = 2;
                for (String op : forbidden) {
                    out.write("{\"id\":" + id + ",\"op\":\"" + op + "\",\"token\":\"" + token + "\",\"params\":{}}\n");
                    out.flush();
                    JsonObject reply = com.google.gson.JsonParser.parseString(in.readLine()).getAsJsonObject();
                    assertEquals("ERROR", reply.get("status").getAsString(), op);
                    assertEquals("FORBIDDEN", reply.get("code").getAsString(), op);
                    assertEquals(id, reply.get("id").getAsInt(), op);
                    id++;
                }
                assertEquals(0, handlerRuns.get(), "niciun handler protejat nu a rulat");

                out.write("{\"id\":" + id + ",\"op\":\"LIST_STATIONS\",\"token\":\"" + token + "\"}\n");
                out.flush();
                JsonObject ok = com.google.gson.JsonParser.parseString(in.readLine()).getAsJsonObject();
                assertEquals("OK", ok.get("status").getAsString());
                assertEquals(1, handlerRuns.get());
            }
        }
    }
}