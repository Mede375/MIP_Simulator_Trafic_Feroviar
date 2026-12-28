package ro.rail.server.command;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonObject;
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
import ro.rail.server.service.DaySnapshot;
import ro.rail.server.service.ManualSimulationClock;
import ro.rail.server.service.RunStore;
import ro.rail.server.service.SimulationService;

/** Operația GET_SCHEDULE prin dispecer: autorizare, validări, coduri de eroare, răspuns. */
class ScheduleHandlersTest {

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
        ScheduleHandlers.register(dispatcher, simulation);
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

    private static JsonObject params(String train) {
        JsonObject p = new JsonObject();
        if (train != null) {
            p.addProperty("train", train);
        }
        return p;
    }

    private Response get(String token, JsonObject params) {
        return dispatcher.process(new Request(5, Operation.GET_SCHEDULE, token, params), connection);
    }

    private void delay(String train, String station, int minutes) {
        JsonObject p = params(train);
        p.addProperty("station", station);
        p.addProperty("minutes", minutes);
        assertTrue(dispatcher.process(new Request(6, Operation.ADD_DELAY, operatorToken, p), connection).isOk());
    }

    @Test
    void onTimeTrainShowsPlannedEqualToActualAndZeroDelays() {
        Response r = get(viewerToken, params("IR1621"));

        assertTrue(r.isOk(), String.valueOf(r.message()));
        assertEquals("IR1621", r.data().get("train").getAsString());
        assertEquals(0, r.data().get("delay").getAsInt());
        var stops = r.data().getAsJsonArray("stops");
        assertEquals(3, stops.size());
        var plo = stops.get(1).getAsJsonObject();
        assertEquals("PLO", plo.get("station").getAsString());
        assertEquals("09:00", plo.get("plannedArrival").getAsString());
        assertEquals("09:00", plo.get("actualArrival").getAsString());
        assertEquals("09:05", plo.get("actualDeparture").getAsString());
        assertEquals(0, plo.get("delay").getAsInt());
        assertTrue(stops.get(0).getAsJsonObject().get("plannedArrival").isJsonNull());
        assertTrue(stops.get(2).getAsJsonObject().get("plannedDeparture").isJsonNull());
    }

    @Test
    void afterADelayThePlannedTimesStayAndTheActualOnesShift() {
        delay("IR1621", "PLO", 15);

        var stops = get(operatorToken, params("IR1621")).data().getAsJsonArray("stops");

        var plo = stops.get(1).getAsJsonObject();
        assertEquals("09:00", plo.get("plannedArrival").getAsString());
        assertEquals("09:15", plo.get("actualArrival").getAsString());
        assertEquals("09:20", plo.get("actualDeparture").getAsString());
        assertEquals(15, plo.get("delay").getAsInt());
        assertEquals(0, stops.get(0).getAsJsonObject().get("delay").getAsInt());
        assertEquals("11:00", stops.get(2).getAsJsonObject().get("plannedArrival").getAsString());
        assertEquals("11:15", stops.get(2).getAsJsonObject().get("actualArrival").getAsString());
        assertEquals(15, stops.get(2).getAsJsonObject().get("delay").getAsInt());
    }

    @Test
    void readingDoesNotChangeTheState() {
        delay("IR1621", "PLO", 15);
        TrainRun before = simulation.run("IR1621").orElseThrow();

        get(viewerToken, params("IR1621"));
        get(viewerToken, params("IR1621"));

        assertEquals(before, simulation.run("IR1621").orElseThrow());
    }

    @Test
    void trainIdIsTrimmed() {
        assertTrue(get(viewerToken, params("  IR1621 ")).isOk());
    }

    @Test
    void unknownTrainIsNotFound() {
        assertEquals(ErrorCode.NOT_FOUND, get(viewerToken, params("NU-EXISTA")).code());
    }

    @Test
    void missingOrBlankTrainIsValidation() {
        assertEquals(ErrorCode.VALIDATION, get(viewerToken, params(null)).code());
        assertEquals(ErrorCode.VALIDATION, get(viewerToken, params("  ")).code());
    }

    @Test
    void noTokenIsAuthRequired() {
        assertEquals(ErrorCode.AUTH_REQUIRED, get(null, params("IR1621")).code());
    }

    @Test
    void aFalseTokenIsAuthRequired() {
        assertEquals(ErrorCode.AUTH_REQUIRED, get("token-fals", params("IR1621")).code());
    }
}