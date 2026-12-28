package ro.rail.server.command;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import ro.rail.common.model.Role;
import ro.rail.common.model.Station;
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
import ro.rail.server.service.InMemoryStationDao;
import ro.rail.server.service.InMemoryTrainDao;
import ro.rail.server.service.InMemoryTrainRunDao;
import ro.rail.server.service.NetworkService;

/** CREATE/UPDATE/DELETE/GET_TRAIN prin dispecer: roluri, formatul traseului, validări. */
class TrainHandlersTest {

    private static final LocalDate TODAY = LocalDate.of(2026, 11, 16);

    private InMemoryTrainDao trainDao;
    private InMemoryTrainRunDao runDao;
    private CommandDispatcher dispatcher;
    private ClientConnection connection;
    private String adminToken;
    private String operatorToken;
    private String viewerToken;

    @BeforeEach
    void setUp() {
        InMemoryStationDao stationDao = new InMemoryStationDao();
        trainDao = new InMemoryTrainDao();
        runDao = new InMemoryTrainRunDao();
        stationDao.insert(new Station("BRV", "Brașov", 4));
        stationDao.insert(new Station("PLO", "Ploiești", 2));
        stationDao.insert(new Station("BUC", "București Nord", 8));
        NetworkService network = new NetworkService(InMemoryUserDao.transactor(), stationDao, trainDao, runDao,
                () -> Optional.of(TODAY), () -> { });

        InMemoryUserDao users = new InMemoryUserDao();
        SessionManager sessions = new SessionManager();
        AuthService auth = new AuthService(InMemoryUserDao.transactor(), users, new PasswordHasher(1000), sessions);
        users.insert(User.newUser("admin1", auth.hashPassword("Admin#123"), Role.ADMIN));
        users.insert(User.newUser("operator1", auth.hashPassword("Operator#1"), Role.OPERATOR));
        users.insert(User.newUser("vizitator", auth.hashPassword("Viewer#1"), Role.VIEWER));
        AuthorizationService authz = new AuthorizationService();
        dispatcher = new CommandDispatcher(sessions, authz);
        AuthHandlers.register(dispatcher, auth, authz);
        TrainHandlers.register(dispatcher, network);
        connection = new ClientConnection(1, "127.0.0.1:1");
        adminToken = login("admin1", "Admin#123");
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

    private static JsonObject stop(String station, String arrival, String departure) {
        JsonObject o = new JsonObject();
        o.addProperty("station", station);
        if (arrival != null) {
            o.addProperty("arrival", arrival);
        }
        if (departure != null) {
            o.addProperty("departure", departure);
        }
        return o;
    }

    private static JsonArray stops(JsonObject... stops) {
        JsonArray array = new JsonArray();
        for (JsonObject s : stops) {
            array.add(s);
        }
        return array;
    }

    private static JsonArray threeStops() {
        return stops(stop("BRV", null, "08:00"), stop("PLO", "09:30", "09:35"), stop("BUC", "11:00", null));
    }

    private static JsonObject train(String id, String name, JsonArray stops) {
        JsonObject p = new JsonObject();
        p.addProperty("id", id);
        if (name != null) {
            p.addProperty("name", name);
        }
        if (stops != null) {
            p.add("stops", stops);
        }
        return p;
    }

    private static JsonObject id(String id) {
        return train(id, null, null);
    }

    private Response create(String id) {
        return send(Operation.CREATE_TRAIN, adminToken, train(id, "InterRegio", threeStops()));
    }

    // ---- create / get ----------------------------------------------------------------------------

    @Test
    void anAdminCreatesATrainAndEveryoneCanReadIt() {
        Response created = create("IR1621");

        assertTrue(created.isOk(), String.valueOf(created.message()));
        assertEquals("IR1621", created.data().get("id").getAsString());
        assertEquals("InterRegio", created.data().get("name").getAsString());
        JsonArray route = created.data().getAsJsonArray("stops");
        assertEquals(3, route.size());
        assertEquals(1, route.get(0).getAsJsonObject().get("seq").getAsInt());
        assertEquals("08:00", route.get(0).getAsJsonObject().get("departure").getAsString());
        assertTrue(route.get(0).getAsJsonObject().get("arrival").isJsonNull());
        assertEquals("09:30", route.get(1).getAsJsonObject().get("arrival").getAsString());
        assertEquals(3, route.get(2).getAsJsonObject().get("seq").getAsInt());
        assertTrue(runDao.findByTrainAndDate("IR1621", TODAY).isPresent());

        for (String token : List.of(viewerToken, operatorToken, adminToken)) {
            Response r = send(Operation.GET_TRAIN, token, id("IR1621"));
            assertTrue(r.isOk());
            assertEquals(3, r.data().getAsJsonArray("stops").size());
        }
    }

    @Test
    void getTrainNotFoundAndMissingId() {
        assertEquals(ErrorCode.NOT_FOUND, send(Operation.GET_TRAIN, viewerToken, id("NU")).code());
        assertEquals(ErrorCode.VALIDATION, send(Operation.GET_TRAIN, viewerToken, new JsonObject()).code());
        assertEquals(ErrorCode.AUTH_REQUIRED, send(Operation.GET_TRAIN, null, id("IR1621")).code());
    }

    @Test
    void onlyAnAdminMayEditTrains() {
        create("IR1621");
        for (String token : List.of(viewerToken, operatorToken)) {
            assertEquals(ErrorCode.FORBIDDEN, send(Operation.CREATE_TRAIN, token, train("X1", null, threeStops())).code());
            assertEquals(ErrorCode.FORBIDDEN, send(Operation.UPDATE_TRAIN, token, train("IR1621", "Alt", null)).code());
            assertEquals(ErrorCode.FORBIDDEN, send(Operation.DELETE_TRAIN, token, id("IR1621")).code());
        }
        assertEquals(1, trainDao.findAll().size());
        assertEquals("InterRegio", trainDao.findById("IR1621").orElseThrow().name());
    }

    @Test
    void invalidRoutesAreValidationErrors() {
        // lipsește lista de opriri
        assertEquals(ErrorCode.VALIDATION, send(Operation.CREATE_TRAIN, adminToken, train("T1", null, null)).code());
        // o singură oprire
        assertEquals(ErrorCode.VALIDATION, send(Operation.CREATE_TRAIN, adminToken,
                train("T1", null, stops(stop("BRV", null, "08:00")))).code());
        // sosire înaintea plecării anterioare
        assertEquals(ErrorCode.VALIDATION, send(Operation.CREATE_TRAIN, adminToken, train("T1", null,
                stops(stop("BRV", null, "10:00"), stop("BUC", "09:00", null)))).code());
        // ora greșită
        assertEquals(ErrorCode.VALIDATION, send(Operation.CREATE_TRAIN, adminToken, train("T1", null,
                stops(stop("BRV", null, "8"), stop("BUC", "09:00", null)))).code());
        assertEquals(ErrorCode.VALIDATION, send(Operation.CREATE_TRAIN, adminToken, train("T1", null,
                stops(stop("BRV", null, "25:00"), stop("BUC", "26:00", null)))).code());
        // prima oprire cu sosire, ultima cu plecare
        assertEquals(ErrorCode.VALIDATION, send(Operation.CREATE_TRAIN, adminToken, train("T1", null,
                stops(stop("BRV", "07:00", "08:00"), stop("BUC", "09:00", null)))).code());
        assertEquals(ErrorCode.VALIDATION, send(Operation.CREATE_TRAIN, adminToken, train("T1", null,
                stops(stop("BRV", null, "08:00"), stop("BUC", "09:00", "09:10")))).code());
        // oprire intermediară fără plecare
        assertEquals(ErrorCode.VALIDATION, send(Operation.CREATE_TRAIN, adminToken, train("T1", null,
                stops(stop("BRV", null, "08:00"), stop("PLO", "09:00", null), stop("BUC", "10:00", null)))).code());
        // oprire care nu e obiect
        JsonArray notObjects = new JsonArray();
        notObjects.add("BRV");
        assertEquals(ErrorCode.VALIDATION, send(Operation.CREATE_TRAIN, adminToken, train("T1", null, notObjects)).code());
        JsonObject notAList = train("T1", null, null);
        notAList.addProperty("stops", "BRV,BUC");
        assertEquals(ErrorCode.VALIDATION, send(Operation.CREATE_TRAIN, adminToken, notAList).code());
        // oprire fără gară
        assertEquals(ErrorCode.VALIDATION, send(Operation.CREATE_TRAIN, adminToken, train("T1", null,
                stops(stop(" ", null, "08:00"), stop("BUC", "09:00", null)))).code());

        assertTrue(trainDao.findAll().isEmpty());
        assertTrue(runDao.findByDate(TODAY).isEmpty());
    }

    @Test
    void stationsMustExistAndMayNotRepeat() {
        Response unknown = send(Operation.CREATE_TRAIN, adminToken, train("T1", null,
                stops(stop("BRV", null, "08:00"), stop("XXX", "09:00", null))));
        Response repeated = send(Operation.CREATE_TRAIN, adminToken, train("T1", null,
                stops(stop("BRV", null, "08:00"), stop("PLO", "09:00", "09:05"), stop("BRV", "10:00", null))));

        assertEquals(ErrorCode.VALIDATION, unknown.code());
        assertTrue(unknown.message().contains("XXX"));
        assertEquals(ErrorCode.VALIDATION, repeated.code());
        assertTrue(trainDao.findAll().isEmpty());
    }

    @Test
    void aDuplicateTrainIdIsRejected() {
        create("IR1621");

        assertEquals(ErrorCode.VALIDATION, create("IR1621").code());
        assertEquals(1, trainDao.findAll().size());
    }

    // ---- update ------------------------------------------------------------------------------

    @Test
    void updateReplacesTheRouteAndRebuildsTodaysRun() {
        create("IR1621");

        Response r = send(Operation.UPDATE_TRAIN, adminToken, train("IR1621", null,
                stops(stop("BRV", null, "07:00"), stop("BUC", "09:40", null))));

        assertTrue(r.isOk(), String.valueOf(r.message()));
        assertEquals("InterRegio", r.data().get("name").getAsString());
        assertEquals(2, r.data().getAsJsonArray("stops").size());
        assertEquals(2, runDao.findByTrainAndDate("IR1621", TODAY).orElseThrow().stops().size());
    }

    @Test
    void updateCanRenameWithoutTouchingTheRoute() {
        create("IR1621");

        Response r = send(Operation.UPDATE_TRAIN, adminToken, train("IR1621", "Rapid", null));

        assertTrue(r.isOk(), String.valueOf(r.message()));
        assertEquals("Rapid", r.data().get("name").getAsString());
        assertEquals(3, r.data().getAsJsonArray("stops").size());
    }

    @Test
    void updateErrors() {
        create("IR1621");

        assertEquals(ErrorCode.VALIDATION, send(Operation.UPDATE_TRAIN, adminToken, id("IR1621")).code());
        assertEquals(ErrorCode.NOT_FOUND, send(Operation.UPDATE_TRAIN, adminToken, train("NU", "x", null)).code());
        assertEquals(ErrorCode.VALIDATION, send(Operation.UPDATE_TRAIN, adminToken, train("IR1621", null,
                stops(stop("BRV", null, "08:00"), stop("XXX", "09:00", null)))).code());
        assertEquals(ErrorCode.VALIDATION, send(Operation.UPDATE_TRAIN, adminToken, train("IR1621", null,
                stops(stop("BRV", null, "10:00"), stop("BUC", "09:00", null)))).code());
        assertEquals(3, trainDao.findById("IR1621").orElseThrow().stops().size());
    }

    // ---- delete ------------------------------------------------------------------------------

    @Test
    void deleteRemovesTheTrain() {
        create("IR1621");

        Response r = send(Operation.DELETE_TRAIN, adminToken, id(" IR1621 "));

        assertTrue(r.isOk(), String.valueOf(r.message()));
        assertEquals("IR1621", r.data().get("deleted").getAsString());
        assertTrue(trainDao.findById("IR1621").isEmpty());
        assertEquals(ErrorCode.NOT_FOUND, send(Operation.DELETE_TRAIN, adminToken, id("IR1621")).code());
        assertEquals(ErrorCode.VALIDATION, send(Operation.DELETE_TRAIN, adminToken, new JsonObject()).code());
    }
}