package ro.rail.server.dao;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import ro.rail.common.model.Conflict;
import ro.rail.common.model.DayTime;
import ro.rail.server.db.Database;
import ro.rail.server.db.DatabaseException;

/**
 * Implementare JDBC pentru {@link ConflictDao}, folosind {@link Database#connection()}.
 */
public class JdbcConflictDao implements ConflictDao {

    private static final String SELECT_BY_ID_SQL =
            "SELECT c.id, c.service_date, c.station_id, tr.train_id, c.seq, "
                    + "c.wanted_arrival, c.granted_arrival "
                    + "FROM conflict c "
                    + "JOIN train_run tr ON tr.id = c.run_id "
                    + "WHERE c.id = ?";

    private static final String SELECT_BY_DATE_SQL =
            "SELECT c.id, c.service_date, c.station_id, tr.train_id, c.seq, "
                    + "c.wanted_arrival, c.granted_arrival "
                    + "FROM conflict c "
                    + "JOIN train_run tr ON tr.id = c.run_id "
                    + "WHERE c.service_date = ? "
                    + "ORDER BY c.id ASC";

    private static final String SELECT_BY_RUN_ID_SQL =
            "SELECT c.id, c.service_date, c.station_id, tr.train_id, c.seq, "
                    + "c.wanted_arrival, c.granted_arrival "
                    + "FROM conflict c "
                    + "JOIN train_run tr ON tr.id = c.run_id "
                    + "WHERE c.run_id = ? "
                    + "ORDER BY c.seq ASC, c.id ASC";

    private static final String INSERT_SQL =
            "INSERT INTO conflict (service_date, station_id, run_id, seq, capacity, "
                    + "wanted_arrival, granted_arrival, extra_delay_min, detected_at) "
                    + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)";

    private static final String DELETE_BY_ID_SQL =
            "DELETE FROM conflict WHERE id = ?";

    private final Database database;

    public JdbcConflictDao(Database database) {
        this.database = Objects.requireNonNull(database, "database");
    }

    @Override
    public Optional<Conflict> findById(long id) {
        Connection conn = database.connection();
        try (PreparedStatement ps = conn.prepareStatement(SELECT_BY_ID_SQL)) {
            ps.setLong(1, id);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) {
                    return Optional.empty();
                }
                return Optional.of(mapConflict(rs));
            }
        } catch (SQLException e) {
            throw new DatabaseException("Eroare la citirea conflictului cu id=" + id, e);
        }
    }

    @Override
    public List<Conflict> findByDate(LocalDate date) {
        Objects.requireNonNull(date, "date");
        Connection conn = database.connection();
        try (PreparedStatement ps = conn.prepareStatement(SELECT_BY_DATE_SQL)) {
            ps.setString(1, date.toString());
            try (ResultSet rs = ps.executeQuery()) {
                List<Conflict> list = new ArrayList<>();
                while (rs.next()) {
                    list.add(mapConflict(rs));
                }
                return list;
            }
        } catch (SQLException e) {
            throw new DatabaseException("Eroare la listarea conflictelor din " + date, e);
        }
    }

    @Override
    public List<Conflict> findByRunId(long runId) {
        Connection conn = database.connection();
        try (PreparedStatement ps = conn.prepareStatement(SELECT_BY_RUN_ID_SQL)) {
            ps.setLong(1, runId);
            try (ResultSet rs = ps.executeQuery()) {
                List<Conflict> list = new ArrayList<>();
                while (rs.next()) {
                    list.add(mapConflict(rs));
                }
                return list;
            }
        } catch (SQLException e) {
            throw new DatabaseException("Eroare la listarea conflictelor pentru circulația " + runId, e);
        }
    }

    @Override
    public long insert(Conflict conflict, long runId, int capacity, String detectedAt) {
        Objects.requireNonNull(conflict, "conflict");
        Objects.requireNonNull(detectedAt, "detectedAt");
        Connection conn = database.connection();
        try (PreparedStatement ps = conn.prepareStatement(INSERT_SQL, Statement.RETURN_GENERATED_KEYS)) {
            ps.setString(1, conflict.date().toString());
            ps.setString(2, conflict.stationId());
            ps.setLong(3, runId);
            ps.setInt(4, conflict.seq());
            ps.setInt(5, capacity);
            ps.setInt(6, conflict.desiredTime().getMinutes());
            ps.setInt(7, conflict.grantedTime().getMinutes());
            ps.setInt(8, conflict.extraDelayMinutes());
            ps.setString(9, detectedAt);
            ps.executeUpdate();
            try (ResultSet keys = ps.getGeneratedKeys()) {
                if (keys.next()) {
                    return keys.getLong(1);
                }
            }
            throw new DatabaseException("Nu s-a obținut id-ul conflictului inserat");
        } catch (SQLException e) {
            throw new DatabaseException("Nu s-a putut insera conflictul în gara " + conflict.stationId(), e);
        }
    }

    @Override
    public boolean delete(long id) {
        Connection conn = database.connection();
        try (PreparedStatement ps = conn.prepareStatement(DELETE_BY_ID_SQL)) {
            ps.setLong(1, id);
            return ps.executeUpdate() > 0;
        } catch (SQLException e) {
            throw new DatabaseException("Nu s-a putut șterge conflictul " + id, e);
        }
    }

    private static Conflict mapConflict(ResultSet rs) throws SQLException {
        return new Conflict(
                rs.getString("station_id"),
                rs.getString("train_id"),
                LocalDate.parse(rs.getString("service_date")),
                rs.getInt("seq"),
                DayTime.ofMinutes(rs.getInt("wanted_arrival")),
                DayTime.ofMinutes(rs.getInt("granted_arrival"))
        );
    }
}