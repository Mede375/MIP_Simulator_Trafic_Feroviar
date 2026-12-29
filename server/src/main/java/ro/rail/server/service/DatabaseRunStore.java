package ro.rail.server.service;

import java.time.Instant;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import ro.rail.common.model.Conflict;
import ro.rail.common.model.DelayEvent;
import ro.rail.common.model.DelayType;
import ro.rail.common.model.Station;
import ro.rail.common.model.TrainRun;
import ro.rail.server.dao.ConflictDao;
import ro.rail.server.dao.DelayEventDao;
import ro.rail.server.dao.JdbcConflictDao;
import ro.rail.server.dao.JdbcDelayEventDao;
import ro.rail.server.dao.JdbcStationDao;
import ro.rail.server.dao.StationDao;
import ro.rail.server.dao.TrainRunDao;
import ro.rail.server.db.Database;
import ro.rail.server.db.DatabaseException;

/** {@link RunStore} peste SQLite: fiecare operație rulează într-o singură tranzacție. */
public final class DatabaseRunStore implements RunStore {

    private final Database database;
    private final DailyRunService dailyRuns;
    private final TrainRunDao runDao;
    private final DelayEventDao delayEventDao;
    private final ConflictDao conflictDao;
    private final StationDao stationDao;

    public DatabaseRunStore(Database database, DailyRunService dailyRuns, TrainRunDao runDao) {
        this(database, dailyRuns, runDao, new JdbcDelayEventDao(database));
    }

    public DatabaseRunStore(Database database, DailyRunService dailyRuns, TrainRunDao runDao,
                            DelayEventDao delayEventDao) {
        this(database, dailyRuns, runDao, delayEventDao, new JdbcConflictDao(database), new JdbcStationDao(database));
    }

    public DatabaseRunStore(Database database, DailyRunService dailyRuns, TrainRunDao runDao,
                            DelayEventDao delayEventDao, ConflictDao conflictDao, StationDao stationDao) {
        this.database = Objects.requireNonNull(database, "database");
        this.dailyRuns = Objects.requireNonNull(dailyRuns, "dailyRuns");
        this.runDao = Objects.requireNonNull(runDao, "runDao");
        this.delayEventDao = Objects.requireNonNull(delayEventDao, "delayEventDao");
        this.conflictDao = Objects.requireNonNull(conflictDao, "conflictDao");
        this.stationDao = Objects.requireNonNull(stationDao, "stationDao");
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

    @Override
    public Map<String, Integer> stationCapacities() {
        return database.inTransaction(() -> {
            Map<String, Integer> capacities = new HashMap<>();
            for (Station station : stationDao.findAll()) {
                capacities.put(station.id(), station.capacity());
            }
            return capacities;
        });
    }

    @Override
    public void applyChange(DelayChange change) {
        Objects.requireNonNull(change, "change");
        database.inTransaction(() -> {
            Map<String, Long> runIds = writeRuns(change.changedRuns());
            String now = Instant.now().toString();
            DelayEvent manual = change.manualEvent();
            delayEventDao.insert(manual, runIdOf(runIds, manual.trainId()), change.userId(), null, now);
            writeConflicts(runIds, change.conflicts(), change.capacities(), now);
            return null;
        });
    }

    @Override
    public void applyConflicts(List<TrainRun> changedRuns, List<Conflict> conflicts,
                               Map<String, Integer> capacities) {
        Objects.requireNonNull(changedRuns, "changedRuns");
        Objects.requireNonNull(conflicts, "conflicts");
        Objects.requireNonNull(capacities, "capacities");
        database.inTransaction(() -> {
            Map<String, Long> runIds = writeRuns(changedRuns);
            writeConflicts(runIds, conflicts, capacities, Instant.now().toString());
            return null;
        });
    }

    /** Actualizează {@code run_stop} pentru fiecare circulație; întoarce id-ul de circulație pe id de tren. */
    private Map<String, Long> writeRuns(List<TrainRun> changedRuns) {
        Map<String, Long> runIds = new HashMap<>();
        for (TrainRun run : changedRuns) {
            long runId = runDao.findRunId(run.train().id(), run.date())
                    .orElseThrow(() -> new DatabaseException("Circulația trenului " + run.train().id()
                            + " din " + run.date() + " lipsește din baza de date"));
            if (!runDao.updateStops(runId, run)) {
                throw new DatabaseException("Opririle circulației " + runId + " nu au putut fi actualizate");
            }
            runIds.put(run.train().id(), runId);
        }
        return runIds;
    }

    /** Scrie fiecare conflict și întârzierea lui de tip CONFLICT (legată de conflict, fără utilizator). */
    private void writeConflicts(Map<String, Long> runIds, List<Conflict> conflicts,
                                Map<String, Integer> capacities, String now) {
        for (Conflict conflict : conflicts) {
            long runId = runIdOf(runIds, conflict.trainId());
            Integer capacity = capacities.get(conflict.stationId());
            if (capacity == null) {
                throw new DatabaseException("Gara " + conflict.stationId() + " nu are capacitate cunoscută");
            }
            long conflictId = conflictDao.insert(conflict, runId, capacity, now);
            DelayEvent fromConflict = new DelayEvent(conflict.trainId(), conflict.date(), conflict.seq(),
                    conflict.stationId(), conflict.extraDelayMinutes(), DelayType.CONFLICT);
            delayEventDao.insert(fromConflict, runId, null, conflictId, now);
        }
    }

    private static long runIdOf(Map<String, Long> runIds, String trainId) {
        Long runId = runIds.get(trainId);
        if (runId == null) {
            throw new DatabaseException("Trenul " + trainId + " nu face parte din circulațiile modificate");
        }
        return runId;
    }

    private DaySnapshot read(LocalDate date) {
        List<TrainRun> runs = runDao.findByDate(date);
        return new DaySnapshot(date, runs);
    }

    private static IllegalStateException notInitialized() {
        return new IllegalStateException("Baza de date nu are o zi curentă; importați datele mai întâi (--init)");
    }
}