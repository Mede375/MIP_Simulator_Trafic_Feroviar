package ro.rail.server.dao;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import ro.rail.common.model.DayTime;
import ro.rail.common.model.RouteStop;
import ro.rail.common.model.Train;
import ro.rail.server.db.Database;
import ro.rail.server.db.DatabaseException;

/**
 * Implementare JDBC pentru {@link TrainDao}, folosind {@link PreparedStatement} și
 * conexiunea tranzacției active din {@link Database#connection()}.
 */
public class JdbcTrainDao implements TrainDao {

    private static final String SELECT_BY_ID_SQL =
            "SELECT t.id AS train_id, t.name AS train_name, "
                    + "rs.seq, rs.station_id, rs.planned_arrival, rs.planned_departure "
                    + "FROM train t "
                    + "JOIN route_stop rs ON rs.train_id = t.id "
                    + "WHERE t.id = ? "
                    + "ORDER BY rs.seq ASC";

    private static final String SELECT_ALL_SQL =
            "SELECT t.id AS train_id, t.name AS train_name, "
                    + "rs.seq, rs.station_id, rs.planned_arrival, rs.planned_departure "
                    + "FROM train t "
                    + "JOIN route_stop rs ON rs.train_id = t.id "
                    + "ORDER BY t.id ASC, rs.seq ASC";

    private static final String INSERT_TRAIN_SQL =
            "INSERT INTO train (id, name) VALUES (?, ?)";

    private static final String UPDATE_TRAIN_SQL =
            "UPDATE train SET name = ? WHERE id = ?";

    private static final String DELETE_TRAIN_SQL =
            "DELETE FROM train WHERE id = ?";

    private static final String INSERT_ROUTE_STOP_SQL =
            "INSERT INTO route_stop (train_id, seq, station_id, planned_arrival, planned_departure) "
                    + "VALUES (?, ?, ?, ?, ?)";

    private static final String DELETE_ROUTE_STOPS_BY_TRAIN_SQL =
            "DELETE FROM route_stop WHERE train_id = ?";

    private final Database database;

    public JdbcTrainDao(Database database) {
        this.database = Objects.requireNonNull(database, "database");
    }

    @Override
    public Optional<Train> findById(String id) {
        Objects.requireNonNull(id, "id");
        Connection conn = database.connection();
        try (PreparedStatement ps = conn.prepareStatement(SELECT_BY_ID_SQL)) {
            ps.setString(1, id.trim());
            try (ResultSet rs = ps.executeQuery()) {
                List<Train> result = mapTrains(rs);
                return result.isEmpty() ? Optional.empty() : Optional.of(result.get(0));
            }
        } catch (SQLException e) {
            throw new DatabaseException("Eroare la citirea trenului cu id=" + id, e);
        }
    }

    @Override
    public List<Train> findAll() {
        Connection conn = database.connection();
        try (PreparedStatement ps = conn.prepareStatement(SELECT_ALL_SQL);
             ResultSet rs = ps.executeQuery()) {
            return mapTrains(rs);
        } catch (SQLException e) {
            throw new DatabaseException("Eroare la listarea trenurilor", e);
        }
    }

    @Override
    public void insert(Train train) {
        Objects.requireNonNull(train, "train");
        Connection conn = database.connection();
        try {
            try (PreparedStatement ps = conn.prepareStatement(INSERT_TRAIN_SQL)) {
                ps.setString(1, train.id());
                ps.setString(2, train.name());
                ps.executeUpdate();
            }
            insertRouteStops(conn, train);
        } catch (SQLException e) {
            throw new DatabaseException("Nu s-a putut insera trenul " + train.id(), e);
        }
    }

    @Override
    public boolean update(Train train) {
        Objects.requireNonNull(train, "train");
        Connection conn = database.connection();
        try {
            int updatedRows;
            try (PreparedStatement ps = conn.prepareStatement(UPDATE_TRAIN_SQL)) {
                ps.setString(1, train.name());
                ps.setString(2, train.id());
                updatedRows = ps.executeUpdate();
            }
            if (updatedRows == 0) {
                return false;
            }
            try (PreparedStatement delStops = conn.prepareStatement(DELETE_ROUTE_STOPS_BY_TRAIN_SQL)) {
                delStops.setString(1, train.id());
                delStops.executeUpdate();
            }
            insertRouteStops(conn, train);
            return true;
        } catch (SQLException e) {
            throw new DatabaseException("Nu s-a putut actualiza trenul " + train.id(), e);
        }
    }

    @Override
    public boolean delete(String id) {
        Objects.requireNonNull(id, "id");
        Connection conn = database.connection();
        try (PreparedStatement ps = conn.prepareStatement(DELETE_TRAIN_SQL)) {
            ps.setString(1, id.trim());
            return ps.executeUpdate() > 0;
        } catch (SQLException e) {
            throw new DatabaseException("Nu s-a putut șterge trenul " + id, e);
        }
    }

    private static void insertRouteStops(Connection conn, Train train) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(INSERT_ROUTE_STOP_SQL)) {
            for (RouteStop stop : train.stops()) {
                ps.setString(1, train.id());
                ps.setInt(2, stop.seq());
                ps.setString(3, stop.stationId());
                setNullableDayTime(ps, 4, stop.arrival());
                setNullableDayTime(ps, 5, stop.departure());
                ps.addBatch();
            }
            ps.executeBatch();
        }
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

    private static List<Train> mapTrains(ResultSet rs) throws SQLException {
        Map<String, TrainBuilderData> byId = new LinkedHashMap<>();
        while (rs.next()) {
            String trainId = rs.getString("train_id");
            String trainName = rs.getString("train_name");
            int seq = rs.getInt("seq");
            String stationId = rs.getString("station_id");
            DayTime arrival = readDayTime(rs, "planned_arrival");
            DayTime departure = readDayTime(rs, "planned_departure");

            TrainBuilderData data = byId.computeIfAbsent(
                    trainId,
                    id -> new TrainBuilderData(id, trainName)
            );
            data.stops.add(new RouteStop(seq, stationId, arrival, departure));
        }

        List<Train> trains = new ArrayList<>(byId.size());
        for (TrainBuilderData data : byId.values()) {
            trains.add(new Train(data.id, data.name, data.stops));
        }
        return trains;
    }

    private static final class TrainBuilderData {
        private final String id;
        private final String name;
        private final List<RouteStop> stops = new ArrayList<>();

        private TrainBuilderData(String id, String name) {
            this.id = id;
            this.name = name;
        }
    }
}