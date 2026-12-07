package ro.rail.server.dao;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import ro.rail.common.model.Station;
import ro.rail.server.db.Database;
import ro.rail.server.db.DatabaseException;

/**
 * Implementare JDBC pentru {@link StationDao}, folosind {@link PreparedStatement} și
 * conexiunea tranzacției active din {@link Database#connection()}.
 */
public class JdbcStationDao implements StationDao {

    private static final String SELECT_BY_ID_SQL =
            "SELECT id, name, platforms FROM station WHERE id = ?";

    private static final String SELECT_ALL_SQL =
            "SELECT id, name, platforms FROM station ORDER BY id";

    private static final String INSERT_SQL =
            "INSERT INTO station (id, name, platforms) VALUES (?, ?, ?)";

    private static final String UPDATE_SQL =
            "UPDATE station SET name = ?, platforms = ? WHERE id = ?";

    private static final String DELETE_BY_ID_SQL =
            "DELETE FROM station WHERE id = ?";

    private final Database database;

    public JdbcStationDao(Database database) {
        this.database = Objects.requireNonNull(database, "database");
    }

    @Override
    public Optional<Station> findById(String id) {
        Objects.requireNonNull(id, "id");
        Connection conn = database.connection();
        try (PreparedStatement ps = conn.prepareStatement(SELECT_BY_ID_SQL)) {
            ps.setString(1, id.trim());
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) {
                    return Optional.empty();
                }
                return Optional.of(mapStation(rs));
            }
        } catch (SQLException e) {
            throw new DatabaseException("Eroare la citirea gării cu id=" + id, e);
        }
    }

    @Override
    public List<Station> findAll() {
        Connection conn = database.connection();
        try (PreparedStatement ps = conn.prepareStatement(SELECT_ALL_SQL);
             ResultSet rs = ps.executeQuery()) {
            List<Station> stations = new ArrayList<>();
            while (rs.next()) {
                stations.add(mapStation(rs));
            }
            return stations;
        } catch (SQLException e) {
            throw new DatabaseException("Eroare la listarea gărilor", e);
        }
    }

    @Override
    public void insert(Station station) {
        Objects.requireNonNull(station, "station");
        Connection conn = database.connection();
        try (PreparedStatement ps = conn.prepareStatement(INSERT_SQL)) {
            ps.setString(1, station.id());
            ps.setString(2, station.name());
            ps.setInt(3, station.platforms());
            ps.executeUpdate();
        } catch (SQLException e) {
            throw new DatabaseException("Nu s-a putut insera gara " + station.id(), e);
        }
    }

    @Override
    public boolean update(Station station) {
        Objects.requireNonNull(station, "station");
        Connection conn = database.connection();
        try (PreparedStatement ps = conn.prepareStatement(UPDATE_SQL)) {
            ps.setString(1, station.name());
            ps.setInt(2, station.platforms());
            ps.setString(3, station.id());
            return ps.executeUpdate() > 0;
        } catch (SQLException e) {
            throw new DatabaseException("Nu s-a putut actualiza gara " + station.id(), e);
        }
    }

    @Override
    public boolean delete(String id) {
        Objects.requireNonNull(id, "id");
        Connection conn = database.connection();
        try (PreparedStatement ps = conn.prepareStatement(DELETE_BY_ID_SQL)) {
            ps.setString(1, id.trim());
            return ps.executeUpdate() > 0;
        } catch (SQLException e) {
            throw new DatabaseException("Nu s-a putut șterge gara " + id, e);
        }
    }

    private static Station mapStation(ResultSet rs) throws SQLException {
        return new Station(
                rs.getString("id"),
                rs.getString("name"),
                rs.getInt("platforms")
        );
    }
}