package ro.rail.server.report;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.sql.PreparedStatement;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import ro.rail.common.model.Station;
import ro.rail.server.dao.AppMetaDao;
import ro.rail.server.dao.JdbcAppMetaDao;
import ro.rail.server.dao.JdbcConflictDao;
import ro.rail.server.dao.JdbcStationDao;
import ro.rail.server.dao.JdbcTrainDao;
import ro.rail.server.dao.JdbcTrainRunDao;
import ro.rail.server.dao.TrainDao;
import ro.rail.server.dao.TrainRunDao;
import ro.rail.server.db.Database;
import ro.rail.server.db.SchemaInitializer;
import ro.rail.server.importer.ImportService;
import ro.rail.server.service.DailyRunService;

/** Raportul citit din SQLite real: ziua curentă, ultima săptămână, conflictele. */
class DatabaseReportSourceTest {

    private static final LocalDate TODAY = LocalDate.of(2026, 12, 29);

    @TempDir
    Path dir;

    private Database db;
    private AppMetaDao metaDao;
    private TrainRunDao runDao;
    private JdbcConflictDao conflictDao;
    private DatabaseReportSource source;

    @BeforeEach
    void setUp() {
        db = new Database("jdbc:sqlite:" + dir.resolve("rail.db"));
        new SchemaInitializer(db).ensureSchema();
        TrainDao trainDao = new JdbcTrainDao(db);
        runDao = new JdbcTrainRunDao(db, trainDao);
        metaDao = new JdbcAppMetaDao(db);
        conflictDao = new JdbcConflictDao(db);
        DailyRunService daily = new DailyRunService(db, trainDao, runDao, metaDao);
        JdbcStationDao stationDao = new JdbcStationDao(db);
        db.inTransaction(() -> {
            stationDao.insert(new Station("A", "Gara A", 2));
            stationDao.insert(new Station("B", "Gara B", 2));
            trainDao.insert(ReportFixtures.train("T1", null));
            trainDao.insert(ReportFixtures.train("T2", null));
            metaDao.put(ImportService.KEY_CURRENT_SERVICE_DATE, TODAY.toString());
            return null;
        });
        source = new DatabaseReportSource(db, daily);
    }

    private long addRun(String trainId, LocalDate date, int delay) {
        return db.inTransaction(() -> runDao.insert(ReportFixtures.run(trainId, date, delay)));
    }

    @Test
    void theDayContainsOnlyTodaysRunsAndConflicts() {
        long t1 = addRun("T1", TODAY, 0);
        addRun("T2", TODAY, 12);
        addRun("T1", TODAY.minusDays(1), 40);
        db.inTransaction(() -> conflictDao.insert(ReportFixtures.conflict("T1", TODAY), t1, 2, "2026-12-29T09:00:00"));

        ReportInput input = source.load(ReportPeriod.DAY);

        assertEquals(TODAY, input.from());
        assertEquals(TODAY, input.to());
        assertEquals(1, input.days().size());
        DayRecords today = input.days().get(0);
        assertEquals(TODAY, today.date());
        assertEquals(List.of("T1", "T2"), today.runs().stream().map(r -> r.train().id()).toList());
        assertEquals(1, today.conflicts().size());
    }

    @Test
    void theWeekIncludesTheLastSevenDaysAndSkipsDaysWithoutRuns() {
        addRun("T1", TODAY, 0);
        addRun("T1", TODAY.minusDays(2), 8);
        addRun("T1", TODAY.minusDays(6), 3);   // prima zi a săptămânii: inclusă
        addRun("T1", TODAY.minusDays(7), 99);  // cu o zi prea veche: exclusă

        ReportInput input = source.load(ReportPeriod.WEEK);

        assertEquals(TODAY.minusDays(6), input.from());
        assertEquals(List.of(TODAY.minusDays(6), TODAY.minusDays(2), TODAY),
                input.days().stream().map(DayRecords::date).toList());
    }

    @Test
    void theServiceComputesTheFiguresFromTheDatabase() {
        long t2 = addRun("T2", TODAY, 20);
        addRun("T1", TODAY, 2);
        db.inTransaction(() -> conflictDao.insert(ReportFixtures.conflict("T2", TODAY), t2, 2, "2026-12-29T09:00:00"));

        ReportData data = new ReportDataService(source).build(ReportPeriod.DAY);

        assertEquals(2, data.stats().trains());
        assertEquals(50.0, data.stats().punctualPercent(), 1e-9);
        assertEquals(11.0, data.stats().averageDelay(), 1e-9);
        assertEquals(1, data.stats().conflicts());
        assertEquals("T2", data.delayedTrains().get(0).trainId());
    }

    @Test
    void anEmptyDatabaseDayGivesNoDays() {
        ReportInput input = source.load(ReportPeriod.DAY);

        assertTrue(input.days().isEmpty());
    }

    @Test
    void withoutACurrentDateTheSourceExplainsWhat() {
        db.inTransaction(() -> {
            try (PreparedStatement ps = db.connection().prepareStatement("DELETE FROM app_meta WHERE key = ?")) {
                ps.setString(1, ImportService.KEY_CURRENT_SERVICE_DATE);
                ps.executeUpdate();
            }
            return null;
        });

        assertThrows(IllegalStateException.class, () -> source.load(ReportPeriod.DAY));
    }
}