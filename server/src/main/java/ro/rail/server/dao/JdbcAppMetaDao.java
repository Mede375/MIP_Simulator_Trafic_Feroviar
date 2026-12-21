package ro.rail.server.dao;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Objects;
import java.util.Optional;
import ro.rail.server.db.Database;
import ro.rail.server.db.DatabaseException;

/** Implementare JDBC pentru {@link AppMetaDao}; se apelează în {@code Database.inTransaction}. */
public class JdbcAppMetaDao implements AppMetaDao {

    private static final String SELECT_SQL = "SELECT value FROM app_meta WHERE key = ?";
    private static final String UPSERT_SQL = "INSERT OR REPLACE INTO app_meta (key, value) VALUES (?, ?)";

    private final Database database;

    public JdbcAppMetaDao(Database database) {
        this.database = Objects.requireNonNull(database, "database");
    }

    @Override
    public Optional<String> get(String key) {
        Objects.requireNonNull(key, "key");
        Connection conn = database.connection();
        try (PreparedStatement ps = conn.prepareStatement(SELECT_SQL)) {
            ps.setString(1, key);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? Optional.of(rs.getString(1)) : Optional.empty();
            }
        } catch (SQLException e) {
            throw new DatabaseException("Eroare la citirea cheii app_meta " + key, e);
        }
    }

    @Override
    public void put(String key, String value) {
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(value, "value");
        Connection conn = database.connection();
        try (PreparedStatement ps = conn.prepareStatement(UPSERT_SQL)) {
            ps.setString(1, key);
            ps.setString(2, value);
            ps.executeUpdate();
        } catch (SQLException e) {
            throw new DatabaseException("Eroare la scrierea cheii app_meta " + key, e);
        }
    }
}