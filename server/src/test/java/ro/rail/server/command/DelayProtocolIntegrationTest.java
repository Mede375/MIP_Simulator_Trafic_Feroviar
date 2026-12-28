package ro.rail.server.command;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonObject;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import ro.rail.common.model.DayTime;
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
import ro.rail.server.net.ClientConnection;
import ro.rail.server.service.DaySnapshot;
import ro.rail.server.service.ManualSimulationClock;
import ro.rail.server.service.RunStore;
import ro.rail.server.service.SimulationService;

/**
 * T17.2: propagatorul legat de SimulationService și de protocol. Un handler provizoriu pentru ADD_DELAY
 * (doar previzualizare, fără scriere) arată ce coduri ajung la client; handlerul real vine la T18.
 */
class DelayProtocolIntegrationTest {

    private static final LocalDate DAY = LocalDate.of(2026, 12, 28);

    private SimulationService simulation;
    private CommandDispatcher dispatcher;
    private ClientConnection connection;
    private String operatorToken;
    private String viewerToken;

    private static Train train(String id, DayTime lastArrival) {
        return new Train(id, null, List.of(
                new RouteStop(1, "BRV", null, DayTime.of(8, 0)),
                new RouteStop(2, "PLO", DayTime.of(9, 0), DayTime.of(9, 5)),
                new RouteStop(3, "BUC", lastArrival, null)));
    }

    @BeforeEach
    void setUp() {
        List<TrainRun> runs = List.of(
                TrainRun.scheduled(train("IR1621", DayTime.of(11, 0)), DAY),
                TrainRun.scheduled(train("R2002", DayTime.of(23, 30)), DAY));
        simulation = new SimulationService(new RunStore() {
            @Override
            public DaySnapshot loadCurrentDay() {
                return new DaySnapshot(DAY, runs);
            }

            @Override
            public DaySnapshot advanceDay() {
                throw new UnsupportedOperationException();
            }
        }, new ManualSimulationClock(DayTime.of(7, 0)));
        simulation.start();

        InMemoryUserDao users = new InMemoryUserDao();
        SessionManager sessions = new SessionManager();
        AuthService auth = new AuthService(InMemoryUserDao.transactor(), users, new PasswordHasher(1000), sessions);
        users.insert(User.newUser("operator1", auth.hashPassword("Operator#1"), Role.OPERATOR));
        users.insert(User.newUser("vizitator", auth.hashPassword("Viewer#1"), Role.VIEWER));
        AuthorizationService authz = new AuthorizationService();
        dispatcher = new CommandDispatcher(sessions, authz);
        AuthHandlers.register(dispatcher, auth, authz);
        dispatcher.register(Operation.ADD_DELAY, (request, conn) -> {
            JsonObject p = request.params();
            TrainRun result = simulation.previewDelay(
                    Params.requireString(p, "trainId"), p.get("seq").getAsInt(), p.get("minutes").getAsInt());
            JsonObject data = new JsonObject();
            data.addProperty("destinationDelay", result.stopAt(result.stops().size()).delayMinutes());
            return data;
        });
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

    private Response addDelay(String token, String trainId, int seq, int minutes) {
        JsonObject p = new JsonObject();
        p.addProperty("trainId", trainId);
        p.addProperty("seq", seq);
        p.addProperty("minutes", minutes);
        return dispatcher.process(new Request(5, Operation.ADD_DELAY, token, p), connection);
    }

    @Test
    void anOperatorGetsThePropagatedDelayAtTheDestination() {
        Response r = addDelay(operatorToken, "IR1621", 2, 10);

        assertTrue(r.isOk(), String.valueOf(r.message()));
        assertEquals(10, r.data().get("destinationDelay").getAsInt());
    }

    @Test
    void overflowPast2359ReachesTheClientAsDayOverflow() {
        Response r = addDelay(operatorToken, "R2002", 2, 31);

        assertEquals(ErrorCode.DAY_OVERFLOW, r.code());
        assertEquals(0, simulation.run("R2002").orElseThrow().stopAt(3).delayMinutes());
    }

    @Test
    void justUnderTheLimitStillWorks() {
        Response r = addDelay(operatorToken, "R2002", 2, 29);

        assertTrue(r.isOk());
        assertEquals(29, r.data().get("destinationDelay").getAsInt());
    }

    @Test
    void invalidSeqOrMinutesReachTheClientAsValidation() {
        assertEquals(ErrorCode.VALIDATION, addDelay(operatorToken, "IR1621", 9, 5).code());
        assertEquals(ErrorCode.VALIDATION, addDelay(operatorToken, "IR1621", 1, 0).code());
        assertEquals(ErrorCode.VALIDATION, addDelay(operatorToken, "IR1621", 1, -3).code());
    }

    @Test
    void aViewerCannotEnterDelaysAndNothingIsComputed() {
        Response r = addDelay(viewerToken, "IR1621", 2, 10);

        assertEquals(ErrorCode.FORBIDDEN, r.code());
    }

    @Test
    void theInMemoryStateNeverChangesBecausePreviewDoesNotWrite() {
        TrainRun before = simulation.run("IR1621").orElseThrow();

        addDelay(operatorToken, "IR1621", 1, 20);
        addDelay(operatorToken, "R2002", 1, 600);

        assertEquals(before, simulation.run("IR1621").orElseThrow());
    }
}