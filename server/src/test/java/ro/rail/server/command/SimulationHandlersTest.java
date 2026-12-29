package ro.rail.server.command;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import ro.rail.common.model.Conflict;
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
import ro.rail.server.service.ConflictResolver;
import ro.rail.server.service.DaySnapshot;
import ro.rail.server.service.DelayPropagator;
import ro.rail.server.service.InMemoryStationDao;
import ro.rail.server.service.InMemoryTrainDao;
import ro.rail.server.service.ManualSimulationClock;
import ro.rail.server.service.NetworkService;
import ro.rail.server.service.RunStore;
import ro.rail.server.service.SimulationService;

/** ADVANCE_DAY și GET_OCCUPANCY prin dispecer. */
class SimulationHandlersTest {

    /** Magazie în memorie care știe să treacă la ziua următoare și să primească conflicte. */
    private static final class Store implements RunStore {
        private final InMemoryTrainDao trains;
        private final InMemoryStationDao stations;
        LocalDate day = LocalDate.of(2026, 12, 28);
        final List<List<Conflict>> conflictWrites = new ArrayList<>();

        Store(InMemoryTrainDao trains, InMemoryStationDao stations) {
            this.trains = trains;
            this.stations = stations;
        }

        @Override
        public DaySnapshot loadCurrentDay() {
            return new DaySnapshot(day, trains.findAll().stream().map(t -> TrainRun.scheduled(t, day)).toList());
        }

        @Override
        public DaySnapshot advanceDay() {
            day = day.plusDays(1);
            return loadCurrentDay();
        }

        @Override
        public void applyDelay(TrainRun updated, DelayEvent event, long userId) {
        }

        @Override
        public void applyChange(ro.rail.server.service.DelayChange change) {
        }

        @Override
        public Map<String, Integer> stationCapacities() {
            Map<String, Integer> m = new java.util.HashMap<>();
            stations.findAll().forEach(s -> m.put(s.id(), s.platforms()));
            return m;
        }

        @Override
        public void applyConflicts(List<TrainRun> changed, List<Conflict> conflicts, Map<String, Integer> caps) {
            conflictWrites.add(conflicts);
        }
    }

    private InMemoryStationDao stationDao;
    private InMemoryTrainDao trainDao;
    private Store store;
    private ManualSimulationClock clock;
    private SimulationService simulation;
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
        stationDao.insert(new Station("PLO", "Ploiești Sud", 6));
        stationDao.insert(new Station("BUC", "București Nord", 8));
        trainDao.insert(new Train("IR1621", "InterRegio", List.of(
                new RouteStop(1, "BRV", null, DayTime.of(8, 0)),
                new RouteStop(2, "PLO", DayTime.of(9, 0), DayTime.of(9, 5)),
                new RouteStop(3, "BUC", DayTime.of(10, 0), null))));
        trainDao.insert(new Train("R2002", null, List.of(
                new RouteStop(1, "BUC", null, DayTime.of(12, 0)),
                new RouteStop(2, "BRV", DayTime.of(14, 30), null))));
        store = new Store(trainDao, stationDao);
        clock = new ManualSimulationClock(DayTime.of(7, 0));
        simulation = new SimulationService(store, clock, new DelayPropagator(), new ConflictResolver());
        simulation.start();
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
        DelayHandlers.register(dispatcher, simulation);
        SimulationHandlers.register(dispatcher, network, simulation);
        connection = new ClientConnection(1, "127.0.0.1:1");
        adminToken = login("admin1", "Admin#123");
        operatorToken = login("operator1", "Operator#1");
        viewerToken = login("vizitator", "Viewer#1");
    }

    private String login(String user, String password) {
        JsonObject p = new JsonObject();
        p.addProperty("username", user);
        p.addProperty("password", password);
        return dispatcher.process(new Request(1, Operation.LOGIN, null, p), new ClientConnection(9, "x"))
                .data().get("token").getAsString();
    }

    private Response send(Operation op, String token, JsonObject params) {
        return dispatcher.process(new Request(5, op, token, params), connection);
    }

    private static JsonObject occupancyParams(String station, String time) {
        JsonObject p = new JsonObject();
        if (station != null) {
            p.addProperty("station", station);
        }
        if (time != null) {
            p.addProperty("time", time);
        }
        return p;
    }

    private JsonObject occupancy(String station, String time) {
        Response r = send(Operation.GET_OCCUPANCY, viewerToken, occupancyParams(station, time));
        assertTrue(r.isOk(), String.valueOf(r.message()));
        return r.data();
    }

    // ---- ADVANCE_DAY ------------------------------------------------------------------------------

    @Test
    void onlyAnAdminMayAdvanceTheDay() {
        assertEquals(ErrorCode.FORBIDDEN, send(Operation.ADVANCE_DAY, operatorToken, new JsonObject()).code());
        assertEquals(ErrorCode.FORBIDDEN, send(Operation.ADVANCE_DAY, viewerToken, new JsonObject()).code());
        assertEquals(ErrorCode.AUTH_REQUIRED, send(Operation.ADVANCE_DAY, null, new JsonObject()).code());
        assertEquals(LocalDate.of(2026, 12, 28), simulation.currentDate());
    }

    @Test
    void advancingMovesToTheNextDayAndResetsTheClock() {
        clock.setNow(DayTime.of(15, 30));

        Response r = send(Operation.ADVANCE_DAY, adminToken, new JsonObject());

        assertTrue(r.isOk(), String.valueOf(r.message()));
        assertEquals("2026-12-29", r.data().get("date").getAsString());
        assertEquals(0, r.data().get("conflicts").getAsInt());
        assertEquals(LocalDate.of(2026, 12, 29), simulation.currentDate());
        assertEquals(DayTime.of(0, 0), simulation.now());
        assertEquals(2, simulation.runs().size());
    }

    @Test
    void advancingChecksThePlannedConflictsOfTheNewDay() {
        // PLO are o singură linie și două trenuri sosesc acolo la 09:00
        stationDao.update(new Station("PLO", "Ploiești Sud", 1));
        trainDao.insert(new Train("A100", null, List.of(
                new RouteStop(1, "BRV", null, DayTime.of(8, 30)),
                new RouteStop(2, "PLO", DayTime.of(9, 0), null))));
        trainDao.delete("IR1621");

        trainDao.insert(new Train("B200", null, List.of(
                new RouteStop(1, "BUC", null, DayTime.of(8, 0)),
                new RouteStop(2, "PLO", DayTime.of(9, 0), null))));

        Response r = send(Operation.ADVANCE_DAY, adminToken, new JsonObject());

        assertTrue(r.isOk(), String.valueOf(r.message()));
        assertEquals(1, r.data().get("conflicts").getAsInt());
        assertEquals(1, store.conflictWrites.size());
        assertEquals("B200", store.conflictWrites.get(0).get(0).trainId());
    }

    // ---- GET_OCCUPANCY ----------------------------------------------------------------------------

    @Test
    void occupancyShowsTheCapacityAndWhoIsInTheStation() {
        JsonObject o = occupancy("PLO", "09:03");

        assertEquals("PLO", o.get("station").getAsString());
        assertEquals("Ploiești Sud", o.get("name").getAsString());
        assertEquals(6, o.get("capacity").getAsInt());
        assertEquals("09:03", o.get("time").getAsString());
        assertEquals(1, o.get("occupied").getAsInt());
        assertEquals(5, o.get("free").getAsInt());
        JsonArray trains = o.getAsJsonArray("trains");
        assertEquals(1, trains.size());
        JsonObject t = trains.get(0).getAsJsonObject();
        assertEquals("IR1621", t.get("train").getAsString());
        assertEquals("09:00", t.get("actualArrival").getAsString());
        assertEquals("09:05", t.get("actualDeparture").getAsString());
        assertTrue(t.get("present").getAsBoolean());
    }

    @Test
    void anOccupationIsHalfOpenAndEndsStopsLastOneMinute() {
        // IR1621 pleacă din PLO la 09:05: la 09:05 linia e deja liberă
        assertEquals(1, occupancy("PLO", "09:04").get("occupied").getAsInt());
        assertEquals(0, occupancy("PLO", "09:05").get("occupied").getAsInt());
        assertEquals(0, occupancy("PLO", "08:59").get("occupied").getAsInt());
        // ultima oprire (sosire 10:00 la BUC) ocupă doar minutul 10:00
        assertEquals(1, occupancy("BUC", "10:00").get("occupied").getAsInt());
        assertEquals(0, occupancy("BUC", "10:01").get("occupied").getAsInt());
        // prima oprire (plecare 12:00 din BUC) ocupă doar minutul 12:00
        assertEquals(1, occupancy("BUC", "12:00").get("occupied").getAsInt());
        assertEquals(0, occupancy("BUC", "12:01").get("occupied").getAsInt());
    }

    @Test
    void occupancyListsEveryTrainOfTheStationInTimeOrderEvenWhenNotPresent() {
        JsonObject o = occupancy("BUC", "11:00");

        JsonArray trains = o.getAsJsonArray("trains");
        assertEquals(2, trains.size());
        assertEquals("IR1621", trains.get(0).getAsJsonObject().get("train").getAsString());
        assertEquals("R2002", trains.get(1).getAsJsonObject().get("train").getAsString());
        assertFalse(trains.get(0).getAsJsonObject().get("present").getAsBoolean());
        assertEquals(0, o.get("occupied").getAsInt());
        assertEquals(8, o.get("free").getAsInt());
        assertTrue(trains.get(1).getAsJsonObject().get("actualArrival").isJsonNull());
    }

    @Test
    void withoutATimeTheSimulationClockIsUsed() {
        clock.setNow(DayTime.of(9, 2));

        JsonObject o = occupancy("PLO", null);

        assertEquals("09:02", o.get("time").getAsString());
        assertEquals(1, o.get("occupied").getAsInt());
    }

    @Test
    void occupancyFollowsTheDelays() {
        JsonObject delay = new JsonObject();
        delay.addProperty("train", "IR1621");
        delay.addProperty("station", "PLO");
        delay.addProperty("minutes", 10);
        assertTrue(send(Operation.ADD_DELAY, operatorToken, delay).isOk());

        assertEquals(0, occupancy("PLO", "09:03").get("occupied").getAsInt());
        JsonObject late = occupancy("PLO", "09:12");
        assertEquals(1, late.get("occupied").getAsInt());
        assertEquals(10, late.getAsJsonArray("trains").get(0).getAsJsonObject().get("delay").getAsInt());
        assertEquals("09:10", late.getAsJsonArray("trains").get(0).getAsJsonObject().get("actualArrival").getAsString());
    }

    @Test
    void occupancyRejectsBadInput() {
        assertEquals(ErrorCode.VALIDATION, send(Operation.GET_OCCUPANCY, viewerToken, new JsonObject()).code());
        assertEquals(ErrorCode.NOT_FOUND,
                send(Operation.GET_OCCUPANCY, viewerToken, occupancyParams("XXX", "09:00")).code());
        assertEquals(ErrorCode.VALIDATION,
                send(Operation.GET_OCCUPANCY, viewerToken, occupancyParams("PLO", "9 și ceva")).code());
        assertEquals(ErrorCode.VALIDATION,
                send(Operation.GET_OCCUPANCY, viewerToken, occupancyParams("PLO", "25:00")).code());
        assertEquals(ErrorCode.VALIDATION,
                send(Operation.GET_OCCUPANCY, viewerToken, occupancyParams("PLO", "10:60")).code());
        assertEquals(ErrorCode.AUTH_REQUIRED, send(Operation.GET_OCCUPANCY, null, occupancyParams("PLO", null)).code());
    }
}