package ro.rail.server.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import ro.rail.common.model.DayTime;
import ro.rail.common.model.RouteStop;
import ro.rail.common.model.Station;
import ro.rail.common.model.Train;
import ro.rail.server.dao.AppMetaDao;
import ro.rail.server.dao.JdbcAppMetaDao;
import ro.rail.server.dao.JdbcStationDao;
import ro.rail.server.dao.JdbcTrainDao;
import ro.rail.server.dao.JdbcTrainRunDao;
import ro.rail.server.dao.StationDao;
import ro.rail.server.dao.TrainDao;
import ro.rail.server.dao.TrainRunDao;
import ro.rail.server.db.Database;
import ro.rail.server.db.SchemaInitializer;
import ro.rail.server.importer.ImportService;

/** SimulationService peste SQLite real: încărcarea zilei curente și trecerea în ziua următoare. */
class DatabaseRunStoreTest {

    private static final LocalDate DAY1 = LocalDate.of(2026, 12, 7);

    @TempDir
    Path dir;

    private Database db;
    private TrainDao trainDao;
    private TrainRunDao runDao;
    private AppMetaDao metaDao;
    private DatabaseRunStore store;
    private SimulationService service;

    @BeforeEach
    void setUp() {
        db = new Database("jdbc:sqlite:" + dir.resolve("rail.db"));
        new SchemaInitializer(db).ensureSchema();
        StationDao stationDao = new JdbcStationDao(db);
        trainDao = new JdbcTrainDao(db);
        runDao = new JdbcTrainRunDao(db, trainDao);
        metaDao = new JdbcAppMetaDao(db);
        DailyRunService daily = new DailyRunService(db, trainDao, runDao, metaDao);
        store = new DatabaseRunStore(db, daily, runDao);
        service = new SimulationService(store, new ManualSimulationClock(DayTime.of(10, 0)));

        db.inTransaction(() -> {
            stationDao.insert(new Station("BRV", "Brașov", 4));
            stationDao.insert(new Station("BUC", "București Nord", 8));
            trainDao.insert(train("IR1621", DayTime.of(8, 0)));
            trainDao.insert(train("R2002", DayTime.of(9, 0)));
            return null;
        });
    }

    private static Train train(String id, DayTime departure) {
        return new Train(id, null, List.of(
                new RouteStop(1, "BRV", null, departure),
                new RouteStop(2, "BUC", departure.plus(150), null)));
    }

    private void setCurrentDate(LocalDate date) {
        db.inTransaction(() -> {
            metaDao.put(ImportService.KEY_CURRENT_SERVICE_DATE, date.toString());
            return null;
        });
    }

    private String currentDateInDb() {
        return db.inTransaction(() -> metaDao.get(ImportService.KEY_CURRENT_SERVICE_DATE).orElse(null));
    }

    @Test
    void startLoadsTheCurrentDayAndCreatesMissingRuns() {
        setCurrentDate(DAY1);

        service.start();

        assertEquals(DAY1, service.currentDate());
        assertEquals(List.of("IR1621", "R2002"), service.runs().stream().map(r -> r.train().id()).toList());
        assertTrue(service.runs().stream().flatMap(r -> r.stops().stream()).allMatch(s -> s.delayMinutes() == 0));
    }

    @Test
    void startOnAnUninitializedDatabaseFailsAndChangesNothing() {
        assertThrows(IllegalStateException.class, service::start);

        assertEquals(0, db.inTransaction(() -> runDao.findByDate(DAY1).size()));
    }

    @Test
    void startTwiceDoesNotDuplicateRuns() {
        setCurrentDate(DAY1);

        service.start();
        service.start();

        assertEquals(2, db.inTransaction(() -> runDao.findByDate(DAY1).size()));
    }

    @Test
    void advanceDayPersistsTheNewDateAndItsRuns() {
        setCurrentDate(DAY1);
        service.start();

        LocalDate next = service.advanceDay();

        assertEquals(DAY1.plusDays(1), next);
        assertEquals(next.toString(), currentDateInDb());
        assertEquals(2, db.inTransaction(() -> runDao.findByDate(next).size()));
        assertEquals(2, db.inTransaction(() -> runDao.findByDate(DAY1).size()), "ziua veche rămâne pentru rapoarte");
        assertEquals(DayTime.of(0, 0), service.now());
    }

    @Test
    void aNewServiceOnTheSameDatabaseStartsOnTheAdvancedDay() {
        setCurrentDate(DAY1);
        service.start();
        service.advanceDay();

        SimulationService restarted = new SimulationService(store, new ManualSimulationClock(DayTime.of(0, 0)));
        restarted.start();

        assertEquals(DAY1.plusDays(1), restarted.currentDate());
        assertEquals(2, restarted.runs().size());
    }
}