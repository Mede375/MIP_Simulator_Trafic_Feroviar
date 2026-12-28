package ro.rail.server.command;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonObject;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import ro.rail.common.model.DayTime;
import ro.rail.common.model.Role;
import ro.rail.common.model.RouteStop;
import ro.rail.common.model.Station;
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
import ro.rail.server.net.ClientConnection;
import ro.rail.server.service.InMemoryStationDao;
import ro.rail.server.service.InMemoryTrainDao;
import ro.rail.server.service.NetworkService;

/** Operațiile pentru gări prin dispecer: roluri, validări, coduri de eroare, forma răspunsurilor. */
class StationHandlersTest {

    private InMemoryStationDao stationDao;
    private InMemoryTrainDao trainDao;
    private CommandDispatcher dispatcher;
    private ClientConnection connection;
    private String adminToken;
    private String operatorToken;
    private String viewerToken;

    @BeforeEach
    void setUp() {
        stationDao = new InMemoryStationDao();
        trainDao = new InMemoryTrainDao();
        stationDao.insert(new Station("BRV", "Brașov", 4));
        stationDao.insert(new Station("BUC", "București Nord", 8));
        stationDao.insert(new Station("CLJ", "Cluj-Napoca", 6));
        trainDao.insert(new Train("IR1621", null, List.of(
                new RouteStop(1, "BRV", null, DayTime.of(8, 0)),
                new RouteStop(2, "BUC", DayTime.of(11, 0), null))));
        NetworkService network = new NetworkService(InMemoryUserDao.transactor(), stationDao, trainDao);

        InMemoryUserDao users = new InMemoryUserDao();
        SessionManager sessions = new SessionManager();
        AuthService auth = new AuthService(InMemoryUserDao.transactor(), users, new PasswordHasher(1000), sessions);
        users.insert(User.newUser("admin1", auth.hashPassword("Admin#123"), Role.ADMIN));
        users.insert(User.newUser("operator1", auth.hashPassword("Operator#1"), Role.OPERATOR));
        users.insert(User.newUser("vizitator", auth.hashPassword("Viewer#1"), Role.VIEWER));
        AuthorizationService authz = new AuthorizationService();
        dispatcher = new CommandDispatcher(sessions, authz);
        AuthHandlers.register(dispatcher, auth, authz);
        StationHandlers.register(dispatcher, network);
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

    private static JsonObject station(String id, String name, Object platforms) {
        JsonObject p = new JsonObject();
        if (id != null) {
            p.addProperty("id", id);
        }
        if (name != null) {
            p.addProperty("name", name);
        }
        if (platforms instanceof Number n) {
            p.addProperty("platforms", n);
        } else if (platforms instanceof String s) {
            p.addProperty("platforms", s);
        }
        return p;
    }

    private static JsonObject id(String id) {
        return station(id, null, null);
    }

    // ---- citire ------------------------------------------------------------------------------

    @Test
    void everyRoleCanListStationsAndSeesTheCapacity() {
        for (String token : List.of(viewerToken, operatorToken, adminToken)) {
            Response r = send(Operation.LIST_STATIONS, token, new JsonObject());

            assertTrue(r.isOk(), String.valueOf(r.message()));
            assertEquals(3, r.data().get("count").getAsInt());
            var stations = r.data().getAsJsonArray("stations");
            assertEquals("BRV", stations.get(0).getAsJsonObject().get("id").getAsString());
            assertEquals("Brașov", stations.get(0).getAsJsonObject().get("name").getAsString());
            assertEquals(4, stations.get(0).getAsJsonObject().get("platforms").getAsInt());
            assertEquals("CLJ", stations.get(2).getAsJsonObject().get("id").getAsString());
        }
    }

    @Test
    void getStationReturnsItOrNotFound() {
        Response r = send(Operation.GET_STATION, viewerToken, id("BUC"));

        assertTrue(r.isOk());
        assertEquals("București Nord", r.data().get("name").getAsString());
        assertEquals(8, r.data().get("platforms").getAsInt());
        assertEquals(ErrorCode.NOT_FOUND, send(Operation.GET_STATION, viewerToken, id("XXX")).code());
        assertEquals(ErrorCode.VALIDATION, send(Operation.GET_STATION, viewerToken, new JsonObject()).code());
    }

    @Test
    void noTokenIsAuthRequiredEverywhere() {
        assertEquals(ErrorCode.AUTH_REQUIRED, send(Operation.LIST_STATIONS, null, new JsonObject()).code());
        assertEquals(ErrorCode.AUTH_REQUIRED, send(Operation.CREATE_STATION, null, station("X", "X", 1)).code());
    }

    // ---- roluri ------------------------------------------------------------------------------

    @Test
    void onlyAnAdminMayEditStations() {
        for (String token : List.of(viewerToken, operatorToken)) {
            assertEquals(ErrorCode.FORBIDDEN, send(Operation.CREATE_STATION, token, station("PLO", "Ploiești", 2)).code());
            assertEquals(ErrorCode.FORBIDDEN, send(Operation.UPDATE_STATION, token, station("BRV", "Alt nume", 2)).code());
            assertEquals(ErrorCode.FORBIDDEN, send(Operation.DELETE_STATION, token, id("CLJ")).code());
        }
        assertEquals(3, stationDao.findAll().size());
        assertEquals("Brașov", stationDao.findById("BRV").orElseThrow().name());
    }

    // ---- create ------------------------------------------------------------------------------

    @Test
    void anAdminCreatesAStation() {
        Response r = send(Operation.CREATE_STATION, adminToken, station("  PLO ", " Ploiești Sud ", 3));

        assertTrue(r.isOk(), String.valueOf(r.message()));
        assertEquals("PLO", r.data().get("id").getAsString());
        assertEquals("Ploiești Sud", r.data().get("name").getAsString());
        assertEquals(3, r.data().get("platforms").getAsInt());
        assertEquals(new Station("PLO", "Ploiești Sud", 3), stationDao.findById("PLO").orElseThrow());
    }

    @Test
    void platformsMustBeAtLeastOne() {
        assertEquals(ErrorCode.VALIDATION, send(Operation.CREATE_STATION, adminToken, station("PLO", "Ploiești", 0)).code());
        assertEquals(ErrorCode.VALIDATION, send(Operation.CREATE_STATION, adminToken, station("PLO", "Ploiești", -2)).code());
        assertTrue(stationDao.findById("PLO").isEmpty());
    }

    @Test
    void badOrMissingFieldsAreValidationErrors() {
        assertEquals(ErrorCode.VALIDATION, send(Operation.CREATE_STATION, adminToken, station(null, "Ploiești", 2)).code());
        assertEquals(ErrorCode.VALIDATION, send(Operation.CREATE_STATION, adminToken, station("PLO", null, 2)).code());
        assertEquals(ErrorCode.VALIDATION, send(Operation.CREATE_STATION, adminToken, station("PLO", "   ", 2)).code());
        assertEquals(ErrorCode.VALIDATION, send(Operation.CREATE_STATION, adminToken, station("PLO", "Ploiești", null)).code());
        assertEquals(ErrorCode.VALIDATION, send(Operation.CREATE_STATION, adminToken, station("PLO", "Ploiești", "doua")).code());
        assertEquals(ErrorCode.VALIDATION, send(Operation.CREATE_STATION, adminToken, station("PLO", "Ploiești", 2.5)).code());
        assertEquals(3, stationDao.findAll().size());
    }

    @Test
    void aDuplicateIdOrNameIsRejected() {
        Response sameId = send(Operation.CREATE_STATION, adminToken, station("BRV", "Alt nume", 2));
        Response sameName = send(Operation.CREATE_STATION, adminToken, station("XXX", "Brașov", 2));
        Response sameNameOtherCase = send(Operation.CREATE_STATION, adminToken, station("YYY", "BRAȘOV", 2));

        assertEquals(ErrorCode.VALIDATION, sameId.code());
        assertEquals(ErrorCode.VALIDATION, sameName.code());
        assertEquals(ErrorCode.VALIDATION, sameNameOtherCase.code());
        assertEquals(3, stationDao.findAll().size());
    }

    // ---- update ------------------------------------------------------------------------------

    @Test
    void updateChangesNameAndOrPlatformsButNeverTheId() {
        assertEquals(4, send(Operation.UPDATE_STATION, adminToken, station("BRV", "Brașov Centru", null))
                .data().get("platforms").getAsInt());
        assertEquals("Brașov Centru", stationDao.findById("BRV").orElseThrow().name());

        Response r = send(Operation.UPDATE_STATION, adminToken, station("BRV", null, 7));
        assertEquals("Brașov Centru", r.data().get("name").getAsString());
        assertEquals(7, r.data().get("platforms").getAsInt());

        send(Operation.UPDATE_STATION, adminToken, station("BRV", "Brașov", 5));
        assertEquals(new Station("BRV", "Brașov", 5), stationDao.findById("BRV").orElseThrow());
        assertEquals(3, stationDao.findAll().size());
    }

    @Test
    void updateRejectsBadValuesAndUnknownStations() {
        assertEquals(ErrorCode.VALIDATION, send(Operation.UPDATE_STATION, adminToken, id("BRV")).code()); // nimic de schimbat
        assertEquals(ErrorCode.VALIDATION, send(Operation.UPDATE_STATION, adminToken, station("BRV", null, 0)).code());
        assertEquals(ErrorCode.VALIDATION, send(Operation.UPDATE_STATION, adminToken, station("BRV", null, "trei")).code());
        assertEquals(ErrorCode.VALIDATION, send(Operation.UPDATE_STATION, adminToken, station("BRV", "  ", null)).code());
        assertEquals(ErrorCode.VALIDATION, send(Operation.UPDATE_STATION, adminToken, station("BRV", "București Nord", null)).code());
        assertEquals(ErrorCode.NOT_FOUND, send(Operation.UPDATE_STATION, adminToken, station("XXX", "Nou", 2)).code());
        assertEquals(new Station("BRV", "Brașov", 4), stationDao.findById("BRV").orElseThrow());
    }

    @Test
    void aStationMayKeepItsOwnNameInAnUpdate() {
        Response r = send(Operation.UPDATE_STATION, adminToken, station("BRV", "Brașov", 9));

        assertTrue(r.isOk(), String.valueOf(r.message()));
        assertEquals(9, stationDao.findById("BRV").orElseThrow().platforms());
    }

    // ---- delete ------------------------------------------------------------------------------

    @Test
    void anUnusedStationCanBeDeleted() {
        Response r = send(Operation.DELETE_STATION, adminToken, id(" CLJ "));

        assertTrue(r.isOk(), String.valueOf(r.message()));
        assertEquals("CLJ", r.data().get("deleted").getAsString());
        assertTrue(stationDao.findById("CLJ").isEmpty());
    }

    @Test
    void aStationUsedInARouteCannotBeDeleted() {
        Response r = send(Operation.DELETE_STATION, adminToken, id("BRV"));

        assertEquals(ErrorCode.VALIDATION, r.code());
        assertTrue(r.message().contains("IR1621"));
        assertTrue(stationDao.findById("BRV").isPresent());
    }

    @Test
    void deletingAnUnknownOrMissingStation() {
        assertEquals(ErrorCode.NOT_FOUND, send(Operation.DELETE_STATION, adminToken, id("XXX")).code());
        assertEquals(ErrorCode.VALIDATION, send(Operation.DELETE_STATION, adminToken, new JsonObject()).code());
        assertEquals(3, stationDao.findAll().size());
    }

    @Test
    void aStationBecomesDeletableOnceNoRouteUsesIt() {
        trainDao.delete("IR1621");

        assertTrue(send(Operation.DELETE_STATION, adminToken, id("BRV")).isOk());
    }
}