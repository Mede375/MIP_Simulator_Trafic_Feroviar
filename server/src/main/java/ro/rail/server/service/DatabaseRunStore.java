package ro.rail.server.service;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Objects;
import ro.rail.common.model.DelayEvent;
import ro.rail.common.model.TrainRun;
import ro.rail.server.dao.DelayEventDao;
import ro.rail.server.dao.JdbcDelayEventDao;
import ro.rail.server.dao.TrainRunDao;
import ro.rail.server.db.Database;
import ro.rail.server.db.DatabaseException;

/** {@link RunStore} peste SQLite: fiecare operație rulează într-o singură tranzacție. */
public final class DatabaseRunStore implements RunStore {

    private final Database database;
    private final DailyRunService dailyRuns;
    private final TrainRunDao runDao;
    private final DelayEventDao delayEventDao;

    public DatabaseRunStore(Database database, DailyRunService dailyRuns, TrainRunDao runDao) {
        this(database, dailyRuns, runDao, new JdbcDelayEventDao(database));
    }

    public DatabaseRunStore(Database database, DailyRunService dailyRuns, TrainRunDao runDao,
                            DelayEventDao delayEventDao) {
        this.database = Objects.requireNonNull(database, "database");
        this.dailyRuns = Objects.requireNonNull(dailyRuns, "dailyRuns");
        this.runDao = Objects.requireNonNull(runDao, "runDao");
        this.delayEventDao = Objects.requireNonNull(delayEventDao, "delayEventDao");
    }

    @Override
    public DaySnapshot loadCurrentDay() {
        return database.inTransaction(() -> {
            LocalDate date = dailyRuns.currentDate().orElseThrow(DatabaseRunStore::notInitialized);
            dailyRuns.generateRuns(date);
            return read(date);
        });
    }

    @Override
    public DaySnapshot advanceDay() {
        // advanceDay() și read() se alătură tranzacției exterioare: ori se mută data și se citește ziua nouă,
        // ori nu se schimbă nimic.
        return database.inTransaction(() -> read(dailyRuns.advanceDay()));
    }

    @Override
    public void applyDelay(TrainRun updated, DelayEvent event, long userId) {
        Objects.requireNonNull(updated, "updated");
        Objects.requireNonNull(event, "event");
        database.inTransaction(() -> {
            long runId = runDao.findRunId(updated.train().id(), updated.date())
                    .orElseThrow(() -> new DatabaseException("Circulația trenului " + updated.train().id()
                            + " din " + updated.date() + " lipsește din baza de date"));
            if (!runDao.updateStops(runId, updated)) {
                throw new DatabaseException("Opririle circulației " + runId + " nu au putut fi actualizate");
            }
            delayEventDao.insert(event, runId, userId, null, Instant.now().toString());
            return null;
        });
    }

    private DaySnapshot read(LocalDate date) {
        List<TrainRun> runs = runDao.findByDate(date);
        return new DaySnapshot(date, runs);
    }

    private static IllegalStateException notInitialized() {
        return new IllegalStateException("Baza de date nu are o zi curentă; importați datele mai întâi (--init)");
    }
}