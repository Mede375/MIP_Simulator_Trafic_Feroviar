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
import ro.rail.common.model.DelayEvent;
import ro.rail.common.model.DelayType;
import ro.rail.server.db.Database;
import ro.rail.server.db.DatabaseException;

/**
 * Implementare JDBC pentru {@link DelayEventDao}, folosind {@link Database#connection()}.
 */
public class JdbcDelayEventDao implements DelayEventDao {

    // run_stop nu are coloana station_id: gara se citește din route_stop (același tren și seq).
    private static final String SELECT_BY_ID_SQL =
            "SELECT de.id, tr.train_id, tr.service_date, de.seq, rs.station_id, de.minutes, de.kind "
                    + "FROM delay_event de "
                    + "JOIN train_run tr ON tr.id = de.run_id "
                    + "JOIN route_stop rs ON rs.train_id = tr.train_id AND rs.seq = de.seq "
                    + "WHERE de.id = ?";

    private static final String SELECT_BY_RUN_ID_SQL =
            "SELECT de.id, tr.train_id, tr.service_date, de.seq, rs.station_id, de.minutes, de.kind "
                    + "FROM delay_event de "
                    + "JOIN train_run tr ON tr.id = de.run_id "
                    + "JOIN route_stop rs ON rs.train_id = tr.train_id AND rs.seq = de.seq "
                    + "WHERE de.run_id = ? "
                    + "ORDER BY de.id ASC";

    private static final String INSERT_SQL =
            "INSERT INTO delay_event (run_id, seq, minutes, kind, user_id, conflict_id, created_at) "
                    + "VALUES (?, ?, ?, ?, ?, ?, ?)";

    private static final String DELETE_BY_ID_SQL =
            "DELETE FROM delay_event WHERE id = ?";

    private final Database database;

    public JdbcDelayEventDao(Database database) {
        this.database = Objects.requireNonNull(database, "database");
    }

    @Override
    public Optional<DelayEvent> findById(long id) {
        Connection conn = database.connection();
        try (PreparedStatement ps = conn.prepareStatement(SELECT_BY_ID_SQL)) {
            ps.setLong(1, id);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) {
                    return Optional.empty();
                }
                return Optional.of(mapDelayEvent(rs));
            }
        } catch (SQLException e) {
            throw new DatabaseException("Eroare la citirea evenimentului de întârziere cu id=" + id, e);
        }
    }

    @Override
    public List<DelayEvent> findByRunId(long runId) {
        Connection conn = database.connection();
        try (PreparedStatement ps = conn.prepareStatement(SELECT_BY_RUN_ID_SQL)) {
            ps.setLong(1, runId);
            try (ResultSet rs = ps.executeQuery()) {
                List<DelayEvent> list = new ArrayList<>();
                while (rs.next()) {
                    list.add(mapDelayEvent(rs));
                }
                return list;
            }
        } catch (SQLException e) {
            throw new DatabaseException("Eroare la listarea întârzierilor pentru circulația " + runId, e);
        }
    }

    @Override
    public long insert(DelayEvent event, long runId, Long userId, Long conflictId, String createdAt) {
        Objects.requireNonNull(event, "event");
        Objects.requireNonNull(createdAt, "createdAt");
        Connection conn = database.connection();
        try (PreparedStatement ps = conn.prepareStatement(INSERT_SQL, Statement.RETURN_GENERATED_KEYS)) {
            ps.setLong(1, runId);
            ps.setInt(2, event.seq());
            ps.setInt(3, event.minutes());
            ps.setString(4, event.type().name());
            if (userId == null) {
                ps.setNull(5, Types.INTEGER);
            } else {
                ps.setLong(5, userId);
            }
            if (conflictId == null) {
                ps.setNull(6, Types.INTEGER);
            } else {
                ps.setLong(6, conflictId);
            }
            ps.setString(7, createdAt);
            ps.executeUpdate();
            try (ResultSet keys = ps.getGeneratedKeys()) {
                if (keys.next()) {
                    return keys.getLong(1);
                }
            }
            throw new DatabaseException("Nu s-a obținut id-ul evenimentului de întârziere inserat");
        } catch (SQLException e) {
            throw new DatabaseException("Nu s-a putut insera evenimentul de întârziere", e);
        }
    }

    @Override
    public boolean delete(long id) {
        Connection conn = database.connection();
        try (PreparedStatement ps = conn.prepareStatement(DELETE_BY_ID_SQL)) {
            ps.setLong(1, id);
            return ps.executeUpdate() > 0;
        } catch (SQLException e) {
            throw new DatabaseException("Nu s-a putut șterge evenimentul de întârziere " + id, e);
        }
    }

    private static DelayEvent mapDelayEvent(ResultSet rs) throws SQLException {
        return new DelayEvent(
                rs.getString("train_id"),
                LocalDate.parse(rs.getString("service_date")),
                rs.getInt("seq"),
                rs.getString("station_id"),
                rs.getInt("minutes"),
                DelayType.valueOf(rs.getString("kind"))
        );
    }
}