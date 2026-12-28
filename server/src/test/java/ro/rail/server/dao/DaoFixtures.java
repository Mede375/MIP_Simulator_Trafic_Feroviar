package ro.rail.server.dao;

import java.nio.file.Path;
import java.sql.ResultSet;
import java.sql.Statement;
import java.time.LocalDate;
import java.util.List;
import java.util.concurrent.Callable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.io.TempDir;
import ro.rail.common.model.DayTime;
import ro.rail.common.model.RouteStop;
import ro.rail.common.model.Station;
import ro.rail.common.model.Train;
import ro.rail.server.db.Database;
import ro.rail.server.db.SchemaInitializer;

/**
 * Bază comună pentru testele DAO-urilor circulației: o bază SQLite temporară cu schema creată,
 * trei gări (BRV, PRE, BUC) și trenul IR1621 (BRV 08:00 → PRE 08:25/08:28 → BUC 10:30).
 */
abstract class DaoFixtures {

    static final LocalDate DAY = LocalDate.of(2026, 12, 7);
    static final String CREATED_AT = "2026-12-07T10:15:00";

    @TempDir
    Path dir;

    Database db;
    StationDao stationDao;
    TrainDao trainDao;
    TrainRunDao runDao;
    UserDao userDao;
    ConflictDao conflictDao;
    DelayEventDao delayDao;

    @BeforeEach
    void setUpDatabase() {
        db = new Database("jdbc:sqlite:" + dir.resolve("rail.db"));
        new SchemaInitializer(db).ensureSchema();
        stationDao = new JdbcStationDao(db);
        trainDao = new JdbcTrainDao(db);
        runDao = new JdbcTrainRunDao(db, trainDao);
        userDao = new JdbcUserDao(db);
        conflictDao = new JdbcConflictDao(db);
        delayDao = new JdbcDelayEventDao(db);

        tx(() -> {
            stationDao.insert(new Station("BRV", "Brașov", 4));
            stationDao.insert(new Station("PRE", "Predeal", 3));
            stationDao.insert(new Station("BUC", "București Nord", 8));
            trainDao.insert(train("IR1621", DayTime.of(8, 0)));
            return null;
        });
    }

    /** Rulează lucrarea într-o tranzacție (commit la succes, rollback la excepție). */
    <T> T tx(Callable<T> work) {
        return db.inTransaction(work);
    }

    /** Tren cu trei opriri: BRV (plecare la {@code departure}) → PRE (+25/+28 min) → BUC (+150 min). */
    static Train train(String id, DayTime departure) {
        return new Train(id, id, List.of(
                new RouteStop(1, "BRV", null, departure),
                new RouteStop(2, "PRE", departure.plus(25), departure.plus(28)),
                new RouteStop(3, "BUC", departure.plus(150), null)));
    }

    Train ir1621() {
        return tx(() -> trainDao.findById("IR1621")).orElseThrow();
    }

    /** Inserează circulația planificată a trenului IR1621 în {@link #DAY} și întoarce id-ul ei. */
    long insertRun() {
        return tx(() -> runDao.insert(ro.rail.common.model.TrainRun.scheduled(ir1621(), DAY)));
    }

    /** Rezultatul unei interogări {@code SELECT COUNT(*) ...}. */
    int count(String sql) {
        return tx(() -> {
            try (Statement st = db.connection().createStatement();
                 ResultSet rs = st.executeQuery(sql)) {
                rs.next();
                return rs.getInt(1);
            }
        });
    }
}