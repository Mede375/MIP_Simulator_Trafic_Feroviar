package ro.rail.server.command;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonObject;
import java.net.InetAddress;
import java.net.Socket;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import ro.rail.common.model.DayTime;
import ro.rail.common.model.DelayEvent;
import ro.rail.common.model.Role;
import ro.rail.common.model.RouteStop;
import ro.rail.common.model.Train;
import ro.rail.common.model.TrainRun;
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
import ro.rail.server.auth.SessionManager;
import ro.rail.server.db.DatabaseException;
import ro.rail.server.net.ClientConnection;
import ro.rail.server.net.RailServer;
import ro.rail.server.service.DaySnapshot;
import ro.rail.server.service.ManualSimulationClock;
import ro.rail.server.service.RunStore;
import ro.rail.server.service.SimulationService;

/** Operația ADD_DELAY prin dispecer: autorizare, validări, coduri de eroare, răspuns. */
class DelayHandlersTest {

    private static final LocalDate DAY = LocalDate.of(2026, 12, 28);

    private static final class Store implements RunStore {
        final List<DelayEvent> events = Collections.synchronizedList(new ArrayList<>());
        final List<Long> users = Collections.synchronizedList(new ArrayList<>());
        boolean fail;

        @Override
        public DaySnapshot loadCurrentDay() {
            return new DaySnapshot(DAY, List.of(
                    TrainRun.scheduled(train("IR1621", DayTime.of(11, 0)), DAY),
                    TrainRun.scheduled(train("R2002", DayTime.of(23, 30)), DAY)));
        }

        @Override
        public DaySnapshot advanceDay() {
            throw new UnsupportedOperationException();
        }

        @Override
        public void applyDelay(TrainRun updated, DelayEvent event, long userId) {
            if (fail) {
                throw new DatabaseException("SQLITE_BUSY simulat");
            }
            events.add(event);
            users.add(userId);
        }
    }

    private static Train train(String id, DayTime lastArrival) {
        return new Train(id, null, List.of(
                new RouteStop(1, "BRV", null, DayTime.of(8, 0)),
                new RouteStop(2, "PLO", DayTime.of(9, 0), DayTime.of(9, 5)),
                new RouteStop(3, "BUC", lastArrival, null)));
    }

    private Store store;
    private SimulationService simulation;
    private CommandDispatcher dispatcher;
    private ClientConnection connection;
    private String operatorToken;
    private String viewerToken;
    private long operatorId;

    @BeforeEach
    void setUp() {
        store = new Store();
        simulation = new SimulationService(store, new ManualSimulationClock(DayTime.of(7, 0)));
        simulation.start();

        InMemoryUserDao users = new InMemoryUserDao();
        SessionManager sessions = new SessionManager();
        AuthService auth = new AuthService(InMemoryUserDao.transactor(), users, new PasswordHasher(1000), sessions);
        operatorId = users.insert(User.newUser("operator1", auth.hashPassword("Operator#1"), Role.OPERATOR)).id();
        users.insert(User.newUser("vizitator", auth.hashPassword("Viewer#1"), Role.VIEWER));
        AuthorizationService authz = new AuthorizationService();
        dispatcher = new CommandDispatcher(sessions, authz);
        AuthHandlers.register(dispatcher, auth, authz);
        DelayHandlers.register(dispatcher, simulation);
        connection = new ClientConnection(1, "127.0.0.1:1");
        operatorToken = login("operator1", "Operator#1");
        viewerToken = login("vizitator", "Viewer#1");
    }

    private String login(String user, String password) {
        JsonObject p = new JsonObject();
        p.addProperty("username", user);
        p.addProperty("password", password);
        Response r = dispatcher.process(new Request(1, Operation.LOGIN, null, p), new ClientConnection(9, "x"));
        return r.data().get("token").getAsString();
    }

    private static JsonObject params(String train, String station, Object minutes) {
        JsonObject p = new JsonObject();
        if (train != null) {
            p.addProperty("train", train);
        }
        if (station != null) {
            p.addProperty("station", station);
        }
        if (minutes instanceof Number n) {
            p.addProperty("minutes", n);
        } else if (minutes instanceof String s) {
            p.addProperty("minutes", s);
        }
        return p;
    }

    private Response send(String token, JsonObject params) {
        return dispatcher.process(new Request(7, Operation.ADD_DELAY, token, params), connection);
    }

    @Test
    void anOperatorEntersADelayAndGetsTheRecalculatedSchedule() {
        Response r = send(operatorToken, params("IR1621", "PLO", 15));

        assertTrue(r.isOk(), String.valueOf(r.message()));
        assertEquals("IR1621", r.data().get("train").getAsString());
        assertEquals(15, r.data().get("delay").getAsInt());
        var stops = r.data().getAsJsonArray("stops");
        assertEquals(3, stops.size());
        assertEquals(0, stops.get(0).getAsJsonObject().get("delay").getAsInt());
        assertEquals("09:15", stops.get(1).getAsJsonObject().get("actualArrival").getAsString());
        assertEquals("09:00", stops.get(1).getAsJsonObject().get("plannedArrival").getAsString());
        assertEquals("11:15", stops.get(2).getAsJsonObject().get("actualArrival").getAsString());
        assertTrue(stops.get(2).getAsJsonObject().get("actualDeparture").isJsonNull());
        assertEquals(15, r.data().getAsJsonObject("event").get("minutes").getAsInt());
        assertEquals("MANUAL", r.data().getAsJsonObject("event").get("type").getAsString());
    }

    @Test
    void theDelayIsRecordedForTheUserWhoEnteredIt() {
        send(operatorToken, params("IR1621", "PLO", 15));

        assertEquals(List.of(operatorId), store.users);
        assertEquals(1, store.events.size());
    }

    @Test
    void aViewerIsForbiddenAndNothingHappens() {
        Response r = send(viewerToken, params("IR1621", "PLO", 15));

        assertEquals(ErrorCode.FORBIDDEN, r.code());
        assertTrue(store.events.isEmpty());
        assertEquals(0, simulation.run("IR1621").orElseThrow().stopAt(3).delayMinutes());
    }

    @Test
    void noTokenIsAuthRequired() {
        assertEquals(ErrorCode.AUTH_REQUIRED, send(null, params("IR1621", "PLO", 15)).code());
    }

    @Test
    void missingOrWrongTypedFieldsAreValidationErrors() {
        assertEquals(ErrorCode.VALIDATION, send(operatorToken, params(null, "PLO", 5)).code());
        assertEquals(ErrorCode.VALIDATION, send(operatorToken, params("IR1621", null, 5)).code());
        assertEquals(ErrorCode.VALIDATION, send(operatorToken, params("IR1621", "PLO", null)).code());
        assertEquals(ErrorCode.VALIDATION, send(operatorToken, params("IR1621", "PLO", "cinci")).code());
        assertEquals(ErrorCode.VALIDATION, send(operatorToken, params("IR1621", "PLO", 2.5)).code());
        assertEquals(ErrorCode.VALIDATION, send(operatorToken, params("IR1621", "PLO", 0)).code());
        assertEquals(ErrorCode.VALIDATION, send(operatorToken, params("IR1621", "PLO", -3)).code());
        assertEquals(ErrorCode.VALIDATION, send(operatorToken, params("IR1621", "PLO", 3_000_000_000L)).code());
        assertTrue(store.events.isEmpty());
    }

    @Test
    void unknownTrainIsNotFoundAndStationOffTheRouteIsValidation() {
        assertEquals(ErrorCode.NOT_FOUND, send(operatorToken, params("NU-EXISTA", "PLO", 5)).code());
        assertEquals(ErrorCode.VALIDATION, send(operatorToken, params("IR1621", "CLJ", 5)).code());
    }

    @Test
    void dayOverflowIsReportedAndNothingChanges() {
        Response r = send(operatorToken, params("R2002", "PLO", 31));

        assertEquals(ErrorCode.DAY_OVERFLOW, r.code());
        assertTrue(store.events.isEmpty());
        assertEquals(0, simulation.run("R2002").orElseThrow().stopAt(3).delayMinutes());
    }

    @Test
    void sqlErrorIsDbErrorWithoutDetailsAndMemoryIsUnchanged() {
        store.fail = true;

        Response r = send(operatorToken, params("IR1621", "PLO", 15));

        assertEquals(ErrorCode.DB_ERROR, r.code());
        assertTrue(!String.valueOf(r.message()).contains("SQLITE"));
        assertEquals(0, simulation.run("IR1621").orElseThrow().stopAt(3).delayMinutes());
    }

    @Test
    void worksOverARealSocketWithTheMenuBypassed() throws Exception {
        try (RailServer server = new RailServer(0, 8, 0, dispatcher)) {
            server.start();
            try (Socket socket = new Socket(InetAddress.getLoopbackAddress(), server.port())) {
                socket.setSoTimeout(5000);
                MessageIO io = new MessageIO(socket.getInputStream(), socket.getOutputStream());
                io.send(new Request(1, Operation.ADD_DELAY, operatorToken, params("IR1621", "BRV", 20)));
                Response r = io.receiveResponse();

                assertTrue(r.isOk(), String.valueOf(r.message()));
                assertEquals(1, r.id());
                assertEquals(20, r.data().get("delay").getAsInt());

                io.send(new Request(2, Operation.ADD_DELAY, viewerToken, params("IR1621", "BRV", 20)));
                assertEquals(ErrorCode.FORBIDDEN, io.receiveResponse().code());
            }
        }
        assertEquals(1, store.events.size());
    }
}