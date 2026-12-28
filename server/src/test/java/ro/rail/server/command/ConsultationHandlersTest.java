package ro.rail.server.command;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import ro.rail.common.model.DayTime;
import ro.rail.common.model.DelayEvent;
import ro.rail.common.model.Role;
import ro.rail.common.model.RouteStop;
import ro.rail.common.model.Station;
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
import ro.rail.server.service.InMemoryStationDao;
import ro.rail.server.service.InMemoryTrainDao;
import ro.rail.server.service.ManualSimulationClock;
import ro.rail.server.service.NetworkService;
import ro.rail.server.service.RunStore;
import ro.rail.server.service.SimulationService;

/** LIST_TRAINS (situația circulației) și GET_ROUTE prin dispecer, plus capacitatea gării în LIST_STATIONS. */
class ConsultationHandlersTest {

    private static final LocalDate DAY = LocalDate.of(2026, 12, 28);

    /** Magazie în memorie: circulațiile zilei sunt programate pentru trenurile din {@link InMemoryTrainDao}. */
    private static final class Store implements RunStore {
        private final InMemoryTrainDao trains;

        Store(InMemoryTrainDao trains) {
            this.trains = trains;
        }

        @Override
        public DaySnapshot loadCurrentDay() {
            return new DaySnapshot(DAY, trains.findAll().stream()
                    .filter(t -> !t.id().equals("FARA_CIRCULATIE"))
                    .map(t -> TrainRun.scheduled(t, DAY)).toList());
        }

        @Override
        public DaySnapshot advanceDay() {
            throw new UnsupportedOperationException();
        }

        @Override
        public void applyDelay(TrainRun updated, DelayEvent event, long userId) {
            // nimic de scris: testele citesc starea din memorie
        }
    }

    private InMemoryTrainDao trainDao;
    private NetworkService network;
    private SimulationService simulation;
    private CommandDispatcher dispatcher;
    private ClientConnection connection;
    private String operatorToken;
    private String viewerToken;
    private long operatorId;

    @BeforeEach
    void setUp() {
        InMemoryStationDao stationDao = new InMemoryStationDao();
        trainDao = new InMemoryTrainDao();
        stationDao.insert(new Station("BRV", "Brașov", 4));
        stationDao.insert(new Station("PLO", "Ploiești Sud", 6));
        stationDao.insert(new Station("BUC", "București Nord", 8));
        trainDao.insert(new Train("IR1621", "InterRegio", List.of(
                new RouteStop(1, "BRV", null, DayTime.of(8, 0)),
                new RouteStop(2, "PLO", DayTime.of(9, 0), DayTime.of(9, 5)),
                new RouteStop(3, "BUC", DayTime.of(10, 0), null))));
        trainDao.insert(new Train("R2002", null, List.of(
                new RouteStop(1, "BUC", null, DayTime.of(12, 0)),
                new RouteStop(2, "BRV", DayTime.of(14, 30), null))));
        network = new NetworkService(InMemoryUserDao.transactor(), stationDao, trainDao);
        simulation = new SimulationService(new Store(trainDao), new ManualSimulationClock(DayTime.of(7, 0)));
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
        StationHandlers.register(dispatcher, network);
        ConsultationHandlers.register(dispatcher, network, simulation);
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

    private Response send(Operation op, String token, JsonObject params) {
        return dispatcher.process(new Request(5, op, token, params), connection);
    }

    private static JsonObject train(String id) {
        JsonObject p = new JsonObject();
        if (id != null) {
            p.addProperty("train", id);
        }
        return p;
    }

    private void delay(String train, String station, int minutes) {
        JsonObject p = train(train);
        p.addProperty("station", station);
        p.addProperty("minutes", minutes);
        Response r = send(Operation.ADD_DELAY, operatorToken, p);
        assertTrue(r.isOk(), String.valueOf(r.message()));
    }

    private static JsonObject byId(JsonArray trains, String id) {
        for (var e : trains) {
            if (e.getAsJsonObject().get("id").getAsString().equals(id)) {
                return e.getAsJsonObject();
            }
        }
        throw new AssertionError("lipsește trenul " + id);
    }

    // ---- permisiuni -----------------------------------------------------------------------------

    @Test
    void consultationNeedsASessionButNoSpecialRole() {
        assertTrue(send(Operation.LIST_TRAINS, viewerToken, new JsonObject()).isOk());
        assertTrue(send(Operation.GET_ROUTE, viewerToken, train("IR1621")).isOk());
        assertTrue(send(Operation.LIST_TRAINS, operatorToken, null).isOk());
        assertEquals(ErrorCode.AUTH_REQUIRED, send(Operation.LIST_TRAINS, null, new JsonObject()).code());
        assertEquals(ErrorCode.AUTH_REQUIRED, send(Operation.GET_ROUTE, "token-inventat", train("IR1621")).code());
    }

    // ---- LIST_TRAINS ------------------------------------------------------------------------------

    @Test
    void listShowsEveryTrainWithItsEndsAndNoDelaysInitially() {
        Response r = send(Operation.LIST_TRAINS, viewerToken, new JsonObject());

        assertTrue(r.isOk(), String.valueOf(r.message()));
        assertEquals("2026-12-28", r.data().get("date").getAsString());
        assertEquals(2, r.data().get("count").getAsInt());
        assertEquals(0, r.data().get("delayed").getAsInt());
        JsonObject ir = byId(r.data().getAsJsonArray("trains"), "IR1621");
        assertEquals("InterRegio", ir.get("name").getAsString());
        assertEquals("BRV", ir.get("from").getAsString());
        assertEquals("BUC", ir.get("to").getAsString());
        assertEquals("08:00", ir.get("departure").getAsString());
        assertEquals("10:00", ir.get("arrival").getAsString());
        assertEquals(3, ir.get("stops").getAsInt());
        assertEquals(0, ir.get("delay").getAsInt());
        assertEquals("ON_TIME", ir.get("status").getAsString());
    }

    @Test
    void listShowsTheCurrentDelayOfEachDelayedTrain() {
        delay("IR1621", "PLO", 12);

        Response r = send(Operation.LIST_TRAINS, viewerToken, new JsonObject());

        assertEquals(1, r.data().get("delayed").getAsInt());
        JsonObject ir = byId(r.data().getAsJsonArray("trains"), "IR1621");
        assertEquals("DELAYED", ir.get("status").getAsString());
        assertEquals(12, ir.get("maxDelay").getAsInt());
        assertEquals(12, ir.get("delay").getAsInt()); // se propagă până la destinație
        JsonObject r2 = byId(r.data().getAsJsonArray("trains"), "R2002");
        assertEquals("ON_TIME", r2.get("status").getAsString());
        assertEquals(0, r2.get("delay").getAsInt());
    }

    @Test
    void aTrainWithoutARunTodayIsListedAsNoRun() {
        trainDao.insert(new Train("FARA_CIRCULATIE", null, List.of(
                new RouteStop(1, "BRV", null, DayTime.of(5, 0)),
                new RouteStop(2, "BUC", DayTime.of(7, 0), null))));

        Response r = send(Operation.LIST_TRAINS, viewerToken, new JsonObject());

        assertEquals(3, r.data().get("count").getAsInt());
        JsonObject t = byId(r.data().getAsJsonArray("trains"), "FARA_CIRCULATIE");
        assertEquals("NO_RUN", t.get("status").getAsString());
        assertEquals(0, t.get("delay").getAsInt());
    }

    @Test
    void listIsEmptyWhenThereAreNoTrains() {
        trainDao.delete("IR1621");
        trainDao.delete("R2002");

        Response r = send(Operation.LIST_TRAINS, viewerToken, new JsonObject());

        assertTrue(r.isOk());
        assertEquals(0, r.data().get("count").getAsInt());
        assertEquals(0, r.data().getAsJsonArray("trains").size());
    }

    // ---- GET_ROUTE ----------------------------------------------------------------------------------

    @Test
    void routeShowsStationNamesCapacitiesAndTimes() {
        Response r = send(Operation.GET_ROUTE, viewerToken, train(" IR1621 "));

        assertTrue(r.isOk(), String.valueOf(r.message()));
        assertEquals("IR1621", r.data().get("train").getAsString());
        assertTrue(r.data().get("circulatesToday").getAsBoolean());
        JsonArray stops = r.data().getAsJsonArray("stops");
        assertEquals(3, stops.size());
        JsonObject plo = stops.get(1).getAsJsonObject();
        assertEquals(2, plo.get("seq").getAsInt());
        assertEquals("PLO", plo.get("station").getAsString());
        assertEquals("Ploiești Sud", plo.get("stationName").getAsString());
        assertEquals(6, plo.get("platforms").getAsInt());
        assertEquals(6, plo.get("capacity").getAsInt());
        assertEquals("09:00", plo.get("arrival").getAsString());
        assertEquals("09:05", plo.get("departure").getAsString());
        assertEquals("09:00", plo.get("actualArrival").getAsString());
        assertEquals(0, plo.get("delay").getAsInt());
        assertTrue(stops.get(0).getAsJsonObject().get("arrival").isJsonNull());
        assertTrue(stops.get(2).getAsJsonObject().get("departure").isJsonNull());
    }

    @Test
    void routeShowsActualTimesAndDelayAfterADelay() {
        delay("IR1621", "PLO", 10);

        JsonArray stops = send(Operation.GET_ROUTE, viewerToken, train("IR1621")).data().getAsJsonArray("stops");

        JsonObject buc = stops.get(2).getAsJsonObject();
        assertEquals("10:00", buc.get("arrival").getAsString()); // planificată rămâne neschimbată
        assertEquals("10:10", buc.get("actualArrival").getAsString());
        assertEquals(10, buc.get("delay").getAsInt());
        assertEquals(0, stops.get(0).getAsJsonObject().get("delay").getAsInt());
    }

    @Test
    void routeOfATrainWithoutARunHasPlannedTimesOnly() {
        trainDao.insert(new Train("FARA_CIRCULATIE", null, List.of(
                new RouteStop(1, "BRV", null, DayTime.of(5, 0)),
                new RouteStop(2, "BUC", DayTime.of(7, 0), null))));

        Response r = send(Operation.GET_ROUTE, viewerToken, train("FARA_CIRCULATIE"));

        assertTrue(r.isOk(), String.valueOf(r.message()));
        assertFalse(r.data().get("circulatesToday").getAsBoolean());
        JsonObject last = r.data().getAsJsonArray("stops").get(1).getAsJsonObject();
        assertEquals("07:00", last.get("arrival").getAsString());
        assertTrue(last.get("actualArrival").isJsonNull());
        assertEquals(0, last.get("delay").getAsInt());
    }

    @Test
    void routeRejectsMissingOrUnknownTrains() {
        assertEquals(ErrorCode.VALIDATION, send(Operation.GET_ROUTE, viewerToken, new JsonObject()).code());
        assertEquals(ErrorCode.VALIDATION, send(Operation.GET_ROUTE, viewerToken, train("  ")).code());
        assertEquals(ErrorCode.NOT_FOUND, send(Operation.GET_ROUTE, viewerToken, train("NU_EXISTA")).code());
    }

    // ---- capacitatea gării ----------------------------------------------------------------------

    @Test
    void stationResponsesIncludeTheCapacityAsTheNumberOfLines() {
        Response list = send(Operation.LIST_STATIONS, viewerToken, new JsonObject());

        JsonObject buc = null;
        for (var e : list.data().getAsJsonArray("stations")) {
            if (e.getAsJsonObject().get("id").getAsString().equals("BUC")) {
                buc = e.getAsJsonObject();
            }
        }
        assertEquals(8, buc.get("capacity").getAsInt());
        assertEquals(8, buc.get("platforms").getAsInt());

        JsonObject p = new JsonObject();
        p.addProperty("id", "BRV");
        assertEquals(4, send(Operation.GET_STATION, viewerToken, p).data().get("capacity").getAsInt());
    }
}