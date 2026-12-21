package ro.rail.server.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import ro.rail.common.model.DayTime;
import ro.rail.common.model.RouteStop;
import ro.rail.common.model.Station;
import ro.rail.common.model.Train;
import ro.rail.common.model.TrainRun;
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

class DailyRunServiceTest {

    private static final LocalDate DAY1 = LocalDate.of(2026, 12, 7);

    @TempDir
    Path dir;

    private Database db;
    private TrainDao trainDao;
    private TrainRunDao runDao;
    private AppMetaDao metaDao;
    private DailyRunService service;

    @BeforeEach
    void setUp() {
        db = new Database("jdbc:sqlite:" + dir.resolve("rail.db"));
        new SchemaInitializer(db).ensureSchema();
        StationDao stationDao = new JdbcStationDao(db);
        trainDao = new JdbcTrainDao(db);
        runDao = new JdbcTrainRunDao(db, trainDao);
        metaDao = new JdbcAppMetaDao(db);
        service = new DailyRunService(db, trainDao, runDao, metaDao);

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

    private List<TrainRun> runsOn(LocalDate date) {
        return db.inTransaction(() -> runDao.findByDate(date));
    }

    @Test
    void generatesOneRunPerTrainWithZeroDelays() {
        assertEquals(2, service.generateRuns(DAY1));

        List<TrainRun> runs = runsOn(DAY1);
        assertEquals(List.of("IR1621", "R2002"), runs.stream().map(r -> r.train().id()).toList());
        assertTrue(runs.stream().flatMap(r -> r.stops().stream()).allMatch(s -> s.delayMinutes() == 0));
    }

    @Test
    void generatingTwiceDoesNotDuplicate() {
        service.generateRuns(DAY1);

        assertEquals(0, service.generateRuns(DAY1));
        assertEquals(2, runsOn(DAY1).size());
    }

    @Test
    void generatingCreatesOnlyTheMissingRunsAndKeepsExistingDelays() {
        service.generateRuns(DAY1);
        TrainRun delayed = runsOn(DAY1).get(0);
        TrainRun late = new TrainRun(delayed.train(), DAY1,
                List.of(delayed.stopAt(1), delayed.stopAt(2).withDelay(15)));
        long delayedRunId = findRunId(delayed);
        db.inTransaction(() -> runDao.updateStops(delayedRunId, late));
        db.inTransaction(() -> {
            trainDao.insert(train("R3003", DayTime.of(10, 0)));
            return null;
        });

        assertEquals(1, service.generateRuns(DAY1));

        assertEquals(3, runsOn(DAY1).size());
        TrainRun reloaded = db.inTransaction(() -> runDao.findByTrainAndDate(delayed.train().id(), DAY1)).orElseThrow();
        assertEquals(15, reloaded.stopAt(2).delayMinutes());
    }

    private long findRunId(TrainRun run) {
        // id-ul circulației: se citește direct din tabel, DAO-ul nu îl expune pe TrainRun
        return db.inTransaction(() -> {
            try (var ps = db.connection().prepareStatement(
                    "SELECT id FROM train_run WHERE train_id = ? AND service_date = ?")) {
                ps.setString(1, run.train().id());
                ps.setString(2, run.date().toString());
                try (var rs = ps.executeQuery()) {
                    rs.next();
                    return rs.getLong(1);
                }
            }
        });
    }

    @Test
    void currentDateIsEmptyUntilSetAndThenReadBack() {
        assertEquals(Optional.empty(), service.currentDate());

        setCurrentDate(DAY1);

        assertEquals(Optional.of(DAY1), service.currentDate());
    }

    @Test
    void advanceDayMovesTheDateAndGeneratesTheNewDaysRuns() {
        setCurrentDate(DAY1);
        service.generateRuns(DAY1);

        LocalDate next = service.advanceDay();

        assertEquals(DAY1.plusDays(1), next);
        assertEquals(Optional.of(next), service.currentDate());
        assertEquals(2, runsOn(next).size());
        assertEquals(2, runsOn(DAY1).size());
    }

    @Test
    void advanceDayTwiceMovesTwoDaysWithoutDuplicates() {
        setCurrentDate(DAY1);

        service.advanceDay();
        LocalDate second = service.advanceDay();

        assertEquals(DAY1.plusDays(2), second);
        assertEquals(2, runsOn(DAY1.plusDays(1)).size());
        assertEquals(2, runsOn(second).size());
    }

    @Test
    void advanceDayWhenTomorrowRunsAlreadyExistDoesNotDuplicate() {
        setCurrentDate(DAY1);
        service.generateRuns(DAY1.plusDays(1));

        service.advanceDay();

        assertEquals(2, runsOn(DAY1.plusDays(1)).size());
    }

    @Test
    void advanceDayWithoutACurrentDateIsRefused() {
        assertThrows(IllegalStateException.class, () -> service.advanceDay());
        assertEquals(0, runsOn(DAY1.plusDays(1)).size());
    }
}