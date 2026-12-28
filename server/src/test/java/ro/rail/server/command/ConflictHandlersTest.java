package ro.rail.server.command;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonObject;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import ro.rail.common.model.Conflict;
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
import ro.rail.server.db.DatabaseException;
import ro.rail.server.net.ClientConnection;
import ro.rail.server.service.ConflictSource;
import ro.rail.server.service.DaySnapshot;
import ro.rail.server.service.ManualSimulationClock;
import ro.rail.server.service.RunStore;
import ro.rail.server.service.SimulationService;

/** LIST_CONFLICTS prin dispecer: conținutul răspunsului, filtrele, permisiunile și erorile. */
class ConflictHandlersTest {

    private static final LocalDate DAY = LocalDate.of(2026, 12, 28);

    private static Conflict conflict(String station, String train, LocalDate date, int seq, int wanted, int granted) {
        return new Conflict(station, train, date, seq, DayTime.ofMinutes(wanted), DayTime.ofMinutes(granted));
    }

    private final List<LocalDate> requestedDates = new ArrayList<>();
    private List<Conflict> stored;
    private boolean failReading;
    private CommandDispatcher dispatcher;
    private ClientConnection connection;
    private String viewerToken;
    private String operatorToken;

    @BeforeEach
    void setUp() {
        stored = new ArrayList<>(List.of(
                conflict("PLO", "T2", DAY, 2, 9 * 60 + 10, 9 * 60 + 13),
                conflict("BUC", "T2", DAY, 3, 11 * 60 + 18, 11 * 60 + 20),
                conflict("PLO", "T5", DAY, 2, 14 * 60, 14 * 60 + 7),
                conflict("PLO", "T9", DAY.minusDays(1), 2, 8 * 60, 8 * 60 + 4)));
        ConflictSource source = date -> {
            requestedDates.add(date);
            if (failReading) {
                throw new DatabaseException("SQLITE_BUSY simulat");
            }
            return stored.stream().filter(c -> c.date().equals(date)).toList();
        };
        RunStore runStore = new RunStore() {
            @Override
            public DaySnapshot loadCurrentDay() {
                return new DaySnapshot(DAY, List.of(TrainRun.scheduled(new Train("T1", null, List.of(
                        new RouteStop(1, "A", null, DayTime.of(8, 0)),
                        new RouteStop(2, "B", DayTime.of(9, 0), null))), DAY)));
            }

            @Override
            public DaySnapshot advanceDay() {
                throw new UnsupportedOperationException();
            }
        };
        SimulationService simulation = new SimulationService(runStore, new ManualSimulationClock(DayTime.of(7, 0)));
        simulation.start();

        InMemoryUserDao users = new InMemoryUserDao();
        SessionManager sessions = new SessionManager();
        AuthService auth = new AuthService(InMemoryUserDao.transactor(), users, new PasswordHasher(1000), sessions);
        users.insert(User.newUser("operator1", auth.hashPassword("Operator#1"), Role.OPERATOR));
        users.insert(User.newUser("vizitator", auth.hashPassword("Viewer#1"), Role.VIEWER));
        AuthorizationService authz = new AuthorizationService();
        dispatcher = new CommandDispatcher(sessions, authz);
        AuthHandlers.register(dispatcher, auth, authz);
        ConflictHandlers.register(dispatcher, simulation, source);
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

    private Response list(String token, JsonObject params) {
        return dispatcher.process(new Request(3, Operation.LIST_CONFLICTS, token, params), connection);
    }

    private static JsonObject params(String key, String value) {
        JsonObject p = new JsonObject();
        p.addProperty(key, value);
        return p;
    }

    @Test
    void withoutParametersItListsTheConflictsOfTheCurrentDay() {
        Response r = list(viewerToken, new JsonObject());

        assertTrue(r.isOk(), String.valueOf(r.message()));
        assertEquals("2026-12-28", r.data().get("date").getAsString());
        assertEquals(3, r.data().get("count").getAsInt());
        assertEquals(List.of(DAY), requestedDates);
        var conflicts = r.data().getAsJsonArray("conflicts");
        assertEquals(3, conflicts.size());
        JsonObject first = conflicts.get(0).getAsJsonObject();
        assertEquals("PLO", first.get("station").getAsString());
        assertEquals("T2", first.get("train").getAsString());
        assertEquals(2, first.get("seq").getAsInt());
        assertEquals("09:10", first.get("wanted").getAsString());
        assertEquals("09:13", first.get("granted").getAsString());
        assertEquals(3, first.get("extraDelay").getAsInt());
        assertEquals("T5", conflicts.get(2).getAsJsonObject().get("train").getAsString()); // ordinea detectării
    }

    @Test
    void anOperatorCanListThemToo() {
        assertTrue(list(operatorToken, new JsonObject()).isOk());
    }

    @Test
    void aDayWithoutConflictsGivesAnEmptyList() {
        Response r = list(viewerToken, params("date", "2026-01-01"));

        assertTrue(r.isOk());
        assertEquals(0, r.data().get("count").getAsInt());
        assertTrue(r.data().getAsJsonArray("conflicts").isEmpty());
        assertEquals("2026-01-01", r.data().get("date").getAsString());
    }

    @Test
    void anExplicitDateListsThatDay() {
        Response r = list(viewerToken, params("date", "2026-12-27"));

        assertEquals(1, r.data().get("count").getAsInt());
        assertEquals("T9", r.data().getAsJsonArray("conflicts").get(0).getAsJsonObject().get("train").getAsString());
    }

    @Test
    void filtersByStationAndByTrain() {
        assertEquals(2, list(viewerToken, params("station", "PLO")).data().get("count").getAsInt());
        assertEquals(2, list(viewerToken, params("train", "T2")).data().get("count").getAsInt());
        JsonObject both = params("station", "PLO");
        both.addProperty("train", "T2");
        Response r = list(viewerToken, both);
        assertEquals(1, r.data().get("count").getAsInt());
        assertEquals(0, list(viewerToken, params("station", "NU-EXISTA")).data().get("count").getAsInt());
    }

    @Test
    void filterValuesAreTrimmedAndBlankOnesAreIgnored() {
        assertEquals(2, list(viewerToken, params("station", "  PLO ")).data().get("count").getAsInt());
        assertEquals(3, list(viewerToken, params("station", "  ")).data().get("count").getAsInt());
    }

    @Test
    void anInvalidDateIsValidationError() {
        assertEquals(ErrorCode.VALIDATION, list(viewerToken, params("date", "ieri")).code());
        assertEquals(ErrorCode.VALIDATION, list(viewerToken, params("date", "2026-13-40")).code());
        JsonObject wrongType = new JsonObject();
        wrongType.addProperty("date", 20261228);
        assertEquals(ErrorCode.VALIDATION, list(viewerToken, wrongType).code());
    }

    @Test
    void noTokenIsAuthRequired() {
        assertEquals(ErrorCode.AUTH_REQUIRED, list(null, new JsonObject()).code());
        assertTrue(requestedDates.isEmpty());
    }

    @Test
    void aReadingErrorIsDbErrorWithoutDetails() {
        failReading = true;

        Response r = list(viewerToken, new JsonObject());

        assertEquals(ErrorCode.DB_ERROR, r.code());
        assertTrue(!String.valueOf(r.message()).contains("SQLITE"));
    }
}