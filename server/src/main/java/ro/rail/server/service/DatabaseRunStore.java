package ro.rail.server.service;

import java.time.LocalDate;
import java.util.List;
import java.util.Objects;
import ro.rail.common.model.TrainRun;
import ro.rail.server.dao.TrainRunDao;
import ro.rail.server.db.Database;

/** {@link RunStore} peste SQLite: fiecare operație rulează într-o singură tranzacție. */
public final class DatabaseRunStore implements RunStore {

    private final Database database;
    private final DailyRunService dailyRuns;
    private final TrainRunDao runDao;

    public DatabaseRunStore(Database database, DailyRunService dailyRuns, TrainRunDao runDao) {
        this.database = Objects.requireNonNull(database, "database");
        this.dailyRuns = Objects.requireNonNull(dailyRuns, "dailyRuns");
        this.runDao = Objects.requireNonNull(runDao, "runDao");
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

    private DaySnapshot read(LocalDate date) {
        List<TrainRun> runs = runDao.findByDate(date);
        return new DaySnapshot(date, runs);
    }

    private static IllegalStateException notInitialized() {
        return new IllegalStateException("Baza de date nu are o zi curentă; importați datele mai întâi (--init)");
    }
}