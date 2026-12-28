package ro.rail.server.command;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonObject;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import ro.rail.common.model.DayTime;
import ro.rail.common.model.Role;
import ro.rail.common.model.RouteStop;
import ro.rail.common.model.TrainRun;
import ro.rail.common.model.Train;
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
import ro.rail.server.service.ConflictResolver;
import ro.rail.server.service.DaySnapshot;
import ro.rail.server.service.DelayChange;
import ro.rail.server.service.DelayPropagator;
import ro.rail.server.service.ManualSimulationClock;
import ro.rail.server.service.RunStore;
import ro.rail.server.service.SimulationService;

/** ADD_DELAY prin dispecer, cu rezolvarea conflictelor: forma răspunsului și erorile. */
class DelayConflictHandlersTest {

    private static final LocalDate DAY = LocalDate.of(2026, 12, 28);

    private static final class Store implements RunStore {
        final List<DelayChange> changes = Collections.synchronizedList(new ArrayList<>());
        boolean fail;

        @Override
        public DaySnapshot loadCurrentDay() {
            return new DaySnapshot(DAY, List.of(
                    train("T1", 8 * 60, 9 * 60, 9 * 60 + 5, 11 * 60),
                    train("T2", 8 * 60 + 10, 9 * 60 + 10, 9 * 60 + 15, 11 * 60 + 15),
                    train("T3", 22 * 60 + 30, 23 * 60, 23 * 60 + 30, 23 * 60 + 40),
                    train("T4", 22 * 60 + 40, 23 * 60 + 35, 23 * 60 + 37, 23 * 60 + 50)));
        }

        @Override
        public DaySnapshot advanceDay() {
            throw new UnsupportedOperationException();
        }

        @Override
        public Map<String, Integer> stationCapacities() {
            return Map.of("O", 50, "S", 1, "D", 50);
        }

        @Override
        public void applyChange(DelayChange change) {
            if (fail) {
                throw new DatabaseException("SQLITE_BUSY simulat");
            }
            changes.add(change);
        }
    }

    private static TrainRun train(String id, int oDep, int sArr, int sDep, int dArr) {
        return TrainRun.scheduled(new Train(id, null, List.of(
                new RouteStop(1, "O", null, DayTime.ofMinutes(oDep)),
                new RouteStop(2, "S", DayTime.ofMinutes(sArr), DayTime.ofMinutes(sDep)),
                new RouteStop(3, "D", DayTime.ofMinutes(dArr), null))), DAY);
    }

    private Store store;
    private SimulationService simulation;
    private CommandDispatcher dispatcher;
    private ClientConnection connection;
    private String operatorToken;
    private String viewerToken;

    @BeforeEach
    void setUp() {
        store = new Store();
        simulation = new SimulationService(store, new ManualSimulationClock(DayTime.of(7, 0)),
                new DelayPropagator(), new ConflictResolver());
        simulation.start();

        InMemoryUserDao users = new InMemoryUserDao();
        SessionManager sessions = new SessionManager();
        AuthService auth = new AuthService(InMemoryUserDao.transactor(), users, new PasswordHasher(1000), sessions);
        users.insert(User.newUser("operator1", auth.hashPassword("Operator#1"), Role.OPERATOR));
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

    private Response addDelay(String token, String train, String station, int minutes) {
        JsonObject p = new JsonObject();
        p.addProperty("train", train);
        p.addProperty("station", station);
        p.addProperty("minutes", minutes);
        return dispatcher.process(new Request(7, Operation.ADD_DELAY, token, p), connection);
    }

    @Test
    void theResponseListsTheNewConflictsEvenWhenTheyConcernAnotherTrain() {
        Response r = addDelay(operatorToken, "T1", "O", 8);

        assertTrue(r.isOk(), String.valueOf(r.message()));
        assertEquals("T1", r.data().get("train").getAsString());
        assertEquals(8, r.data().get("delay").getAsInt());
        var conflicts = r.data().getAsJsonArray("conflicts");
        assertEquals(1, conflicts.size());
        JsonObject c = conflicts.get(0).getAsJsonObject();
        assertEquals("S", c.get("station").getAsString());
        assertEquals("T2", c.get("train").getAsString());
        assertEquals("2026-12-28", c.get("date").getAsString());
        assertEquals(2, c.get("seq").getAsInt());
        assertEquals("09:10", c.get("wanted").getAsString());
        assertEquals("09:13", c.get("granted").getAsString());
        assertEquals(3, c.get("extraDelay").getAsInt());
    }

    @Test
    void withoutConflictsTheArrayIsEmpty() {
        Response r = addDelay(operatorToken, "T1", "O", 3);

        assertTrue(r.isOk(), String.valueOf(r.message()));
        assertTrue(r.data().getAsJsonArray("conflicts").isEmpty());
        assertEquals(3, r.data().getAsJsonObject("event").get("minutes").getAsInt());
    }

    @Test
    void theOtherTrainScheduleReflectsTheConflictDelay() {
        addDelay(operatorToken, "T1", "O", 8);

        TrainRun t2 = simulation.run("T2").orElseThrow();
        assertEquals(3, t2.stopAt(3).delayMinutes());
    }

    @Test
    void aViewerIsStillForbiddenAndNothingIsWritten() {
        Response r = addDelay(viewerToken, "T1", "O", 8);

        assertEquals(ErrorCode.FORBIDDEN, r.code());
        assertTrue(store.changes.isEmpty());
    }

    @Test
    void aConflictThatWouldPassMidnightIsDayOverflow() {
        Response r = addDelay(operatorToken, "T3", "O", 15);

        assertEquals(ErrorCode.DAY_OVERFLOW, r.code());
        assertTrue(store.changes.isEmpty());
        assertEquals(0, simulation.run("T4").orElseThrow().stopAt(3).delayMinutes());
    }

    @Test
    void sqlErrorIsDbErrorAndNeitherTrainChanges() {
        store.fail = true;

        Response r = addDelay(operatorToken, "T1", "O", 8);

        assertEquals(ErrorCode.DB_ERROR, r.code());
        assertEquals(0, simulation.run("T1").orElseThrow().stopAt(3).delayMinutes());
        assertEquals(0, simulation.run("T2").orElseThrow().stopAt(3).delayMinutes());
    }
}