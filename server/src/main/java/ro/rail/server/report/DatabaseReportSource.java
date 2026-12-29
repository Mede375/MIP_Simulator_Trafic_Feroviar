package ro.rail.server.report;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import ro.rail.common.model.Conflict;
import ro.rail.common.model.TrainRun;
import ro.rail.server.dao.ConflictDao;
import ro.rail.server.dao.JdbcConflictDao;
import ro.rail.server.dao.JdbcTrainDao;
import ro.rail.server.dao.JdbcTrainRunDao;
import ro.rail.server.dao.TrainRunDao;
import ro.rail.server.db.Database;
import ro.rail.server.service.DailyRunService;

/**
 * {@link ReportSource} peste SQLite. Toată perioada se citește într-o singură tranzacție, deci raportul
 * nu amestecă starea dinainte și de după o întârziere introdusă chiar atunci.
 */
public final class DatabaseReportSource implements ReportSource {

    private final Database database;
    private final DailyRunService dailyRuns;
    private final TrainRunDao runDao;
    private final ConflictDao conflictDao;

    public DatabaseReportSource(Database database, DailyRunService dailyRuns) {
        this(database, dailyRuns, new JdbcTrainRunDao(database, new JdbcTrainDao(database)),
                new JdbcConflictDao(database));
    }

    public DatabaseReportSource(Database database, DailyRunService dailyRuns, TrainRunDao runDao,
                                ConflictDao conflictDao) {
        this.database = Objects.requireNonNull(database, "database");
        this.dailyRuns = Objects.requireNonNull(dailyRuns, "dailyRuns");
        this.runDao = Objects.requireNonNull(runDao, "runDao");
        this.conflictDao = Objects.requireNonNull(conflictDao, "conflictDao");
    }

    @Override
    public ReportInput load(ReportPeriod period) {
        Objects.requireNonNull(period, "period");
        return database.inTransaction(() -> {
            LocalDate to = dailyRuns.currentDate().orElseThrow(() -> new IllegalStateException(
                    "Baza de date nu are o zi curentă; importați datele mai întâi (--init)"));
            LocalDate from = period.firstDay(to);
            List<DayRecords> days = new ArrayList<>();
            for (LocalDate day = from; !day.isAfter(to); day = day.plusDays(1)) {
                List<TrainRun> runs = new ArrayList<>(runDao.findByDate(day));
                if (runs.isEmpty()) {
                    continue;
                }
                runs.sort(Comparator.comparing(r -> r.train().id()));
                List<Conflict> conflicts = conflictDao.findByDate(day);
                days.add(new DayRecords(day, runs, conflicts));
            }
            return new ReportInput(from, to, days);
        });
    }
}