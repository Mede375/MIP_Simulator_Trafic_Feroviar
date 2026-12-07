package ro.rail.server.dao;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Types;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import ro.rail.common.model.DayTime;
import ro.rail.common.model.RouteStop;
import ro.rail.common.model.RunStop;
import ro.rail.common.model.Train;
import ro.rail.common.model.TrainRun;
import ro.rail.server.db.Database;
import ro.rail.server.db.DatabaseException;

/**
 * Implementare JDBC pentru {@link TrainRunDao}, folosind {@link Database#connection()}.
 */
public class JdbcTrainRunDao implements TrainRunDao {

    private static final String SELECT_RUN_BY_ID_SQL =
            "SELECT id, train_id, service_date FROM train_run WHERE id = ?";

    private static final String SELECT_RUN_BY_TRAIN_DATE_SQL =
            "SELECT id, train_id, service_date FROM train_run WHERE train_id = ? AND service_date = ?";

    private static final String SELECT_RUNS_BY_DATE_SQL =
            "SELECT id, train_id, service_date FROM train_run WHERE service_date = ? ORDER BY train_id ASC";

    private static final String SELECT_RUN_STOPS_SQL =
            "SELECT rs.seq, rs.station_id, r.planned_arrival, r.planned_departure, "
                    + "rs.actual_arrival, rs.actual_departure "
                    + "FROM run_stop rs "
                    + "JOIN train_run tr ON tr.id = rs.run_id "
                    + "LEFT JOIN route_stop r ON r.train_id = tr.train_id AND r.seq = rs.seq "
                    + "WHERE rs.run_id = ? "
                    + "ORDER BY rs.seq ASC";

    private static final String INSERT_RUN_SQL =
            "INSERT INTO train_run (train_id, service_date) VALUES (?, ?)";

    private static final String INSERT_RUN_STOP_SQL =
            "INSERT INTO run_stop (run_id, seq, delay_min, actual_arrival, actual_departure, line_no) "
                    + "VALUES (?, ?, ?, ?, ?, ?)";

    private static final String UPDATE_RUN_STOP_SQL =
            "UPDATE run_stop SET delay_min = ?, actual_arrival = ?, actual_departure = ? "
                    + "WHERE run_id = ? AND seq = ?";

    private static final String DELETE_RUN_SQL =
            "DELETE FROM train_run WHERE id = ?";

    private final Database database;
    private final TrainDao trainDao;

    public JdbcTrainRunDao(Database database, TrainDao trainDao) {
        this.database = Objects.requireNonNull(database, "database");
        this.trainDao = Objects.requireNonNull(trainDao, "trainDao");
    }

    @Override
    public Optional<TrainRun> findById(long runId) {
        Connection conn = database.connection();
        try (PreparedStatement ps = conn.prepareStatement(SELECT_RUN_BY_ID_SQL)) {
            ps.setLong(1, runId);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) {
                    return Optional.empty();
                }
                return Optional.of(loadRun(conn, rs.getLong("id"), rs.getString("train_id"), rs.getString("service_date")));
            }
        } catch (SQLException e) {
            throw new DatabaseException("Eroare la citirea circulației cu id=" + runId, e);
        }
    }

    @Override
    public Optional<TrainRun> findByTrainAndDate(String trainId, LocalDate date) {
        Objects.requireNonNull(trainId, "trainId");
        Objects.requireNonNull(date, "date");
        Connection conn = database.connection();
        try (PreparedStatement ps = conn.prepareStatement(SELECT_RUN_BY_TRAIN_DATE_SQL)) {
            ps.setString(1, trainId.trim());
            ps.setString(2, date.toString());
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) {
                    return Optional.empty();
                }
                return Optional.of(loadRun(conn, rs.getLong("id"), rs.getString("train_id"), rs.getString("service_date")));
            }
        } catch (SQLException e) {
            throw new DatabaseException("Eroare la citirea circulației " + trainId + " din " + date, e);
        }
    }

    @Override
    public List<TrainRun> findByDate(LocalDate date) {
        Objects.requireNonNull(date, "date");
        Connection conn = database.connection();
        try (PreparedStatement ps = conn.prepareStatement(SELECT_RUNS_BY_DATE_SQL)) {
            ps.setString(1, date.toString());
            try (ResultSet rs = ps.executeQuery()) {
                List<TrainRun> runs = new ArrayList<>();
                while (rs.next()) {
                    runs.add(loadRun(conn, rs.getLong("id"), rs.getString("train_id"), rs.getString("service_date")));
                }
                return runs;
            }
        } catch (SQLException e) {
            throw new DatabaseException("Eroare la listarea circulațiilor din " + date, e);
        }
    }

    @Override
    public long insert(TrainRun run) {
        Objects.requireNonNull(run, "run");
        Connection conn = database.connection();
        try {
            long runId;
            try (PreparedStatement ps = conn.prepareStatement(INSERT_RUN_SQL, Statement.RETURN_GENERATED_KEYS)) {
                ps.setString(1, run.train().id());
                ps.setString(2, run.date().toString());
                ps.executeUpdate();
                try (ResultSet keys = ps.getGeneratedKeys()) {
                    if (!keys.next()) {
                        throw new DatabaseException("Nu s-a obținut id-ul circulației pentru " + run.train().id());
                    }
                    runId = keys.getLong(1);
                }
            }

            try (PreparedStatement ps = conn.prepareStatement(INSERT_RUN_STOP_SQL)) {
                for (RunStop stop : run.stops()) {
                    ps.setLong(1, runId);
                    ps.setInt(2, stop.seq());
                    ps.setInt(3, Math.max(0, stop.delayMinutes()));
                    setNullableDayTime(ps, 4, stop.actualArrival());
                    setNullableDayTime(ps, 5, stop.actualDeparture());
                    ps.setNull(6, Types.INTEGER);
                    ps.addBatch();
                }
                ps.executeBatch();
            }
            return runId;
        } catch (SQLException e) {
            throw new DatabaseException("Nu s-a putut insera circulația pentru " + run.train().id(), e);
        }
    }

    @Override
    public boolean updateStops(long runId, TrainRun run) {
        Objects.requireNonNull(run, "run");
        Connection conn = database.connection();
        try (PreparedStatement ps = conn.prepareStatement(UPDATE_RUN_STOP_SQL)) {
            int totalUpdated = 0;
            for (RunStop stop : run.stops()) {
                ps.setInt(1, Math.max(0, stop.delayMinutes()));
                setNullableDayTime(ps, 2, stop.actualArrival());
                setNullableDayTime(ps, 3, stop.actualDeparture());
                ps.setLong(4, runId);
                ps.setInt(5, stop.seq());
                totalUpdated += ps.executeUpdate();
            }
            return totalUpdated > 0;
        } catch (SQLException e) {
            throw new DatabaseException("Nu s-au putut actualiza opririle pentru circulația " + runId, e);
        }
    }

    @Override
    public boolean delete(long runId) {
        Connection conn = database.connection();
        try (PreparedStatement ps = conn.prepareStatement(DELETE_RUN_SQL)) {
            ps.setLong(1, runId);
            return ps.executeUpdate() > 0;
        } catch (SQLException e) {
            throw new DatabaseException("Nu s-a putut șterge circulația " + runId, e);
        }
    }

    private TrainRun loadRun(Connection conn, long runId, String trainId, String serviceDate) throws SQLException {
        Train train = trainDao.findById(trainId)
                .orElseThrow(() -> new DatabaseException("Trenul " + trainId + " lipsește pentru circulația " + runId));
        List<RunStop> stops = new ArrayList<>();
        try (PreparedStatement ps = conn.prepareStatement(SELECT_RUN_STOPS_SQL)) {
            ps.setLong(1, runId);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    int seq = rs.getInt("seq");
                    String stationId = rs.getString("station_id");
                    DayTime plannedArr = readDayTime(rs, "planned_arrival");
                    DayTime plannedDep = readDayTime(rs, "planned_departure");
                    DayTime actualArr = readDayTime(rs, "actual_arrival");
                    DayTime actualDep = readDayTime(rs, "actual_departure");

                    // Dacă planned_arrival / planned_departure nu sunt în route_stop, le luăm din Train
                    RouteStop routeStop = train.stopAt(seq);
                    DayTime effPlannedArr = plannedArr != null ? plannedArr : routeStop.arrival();
                    DayTime effPlannedDep = plannedDep != null ? plannedDep : routeStop.departure();
                    DayTime effActualArr = actualArr != null ? actualArr : effPlannedArr;
                    DayTime effActualDep = actualDep != null ? actualDep : effPlannedDep;

                    stops.add(new RunStop(seq, stationId, effPlannedArr, effPlannedDep, effActualArr, effActualDep));
                }
            }
        }
        return new TrainRun(train, LocalDate.parse(serviceDate), stops);
    }

    private static void setNullableDayTime(PreparedStatement ps, int index, DayTime time) throws SQLException {
        if (time == null) {
            ps.setNull(index, Types.INTEGER);
        } else {
            ps.setInt(index, time.getMinutes());
        }
    }

    private static DayTime readDayTime(ResultSet rs, String column) throws SQLException {
        int val = rs.getInt(column);
        if (rs.wasNull()) {
            return null;
        }
        return DayTime.ofMinutes(val);
    }
}