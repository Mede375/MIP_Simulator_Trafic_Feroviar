package ro.rail.server.dao;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import ro.rail.common.model.Role;
import ro.rail.common.model.User;
import ro.rail.server.db.Database;
import ro.rail.server.db.DatabaseException;

/**
 * Implementare JDBC pentru {@link UserDao}, folosind {@link PreparedStatement} și
 * conexiunea tranzacției active din {@link Database#connection()}.
 */
public class JdbcUserDao implements UserDao {

    private static final String SELECT_BY_ID_SQL =
            "SELECT id, username, password_hash, role, active, created_at "
                    + "FROM app_user WHERE id = ?";

    private static final String SELECT_BY_USERNAME_SQL =
            "SELECT id, username, password_hash, role, active, created_at "
                    + "FROM app_user WHERE username = ?";

    private static final String SELECT_ALL_SQL =
            "SELECT id, username, password_hash, role, active, created_at "
                    + "FROM app_user ORDER BY id ASC";

    private static final String INSERT_SQL =
            "INSERT INTO app_user (username, password_hash, role, active, created_at) "
                    + "VALUES (?, ?, ?, ?, ?)";

    private static final String UPDATE_SQL =
            "UPDATE app_user SET username = ?, password_hash = ?, role = ?, active = ? "
                    + "WHERE id = ?";

    private static final String UPDATE_ROLE_SQL =
            "UPDATE app_user SET role = ? WHERE id = ?";

    private static final String UPDATE_ACTIVE_SQL =
            "UPDATE app_user SET active = ? WHERE id = ?";

    private static final String DELETE_BY_ID_SQL =
            "DELETE FROM app_user WHERE id = ?";

    private final Database database;

    public JdbcUserDao(Database database) {
        this.database = Objects.requireNonNull(database, "database");
    }

    @Override
    public Optional<User> findById(long id) {
        Connection conn = database.connection();
        try (PreparedStatement ps = conn.prepareStatement(SELECT_BY_ID_SQL)) {
            ps.setLong(1, id);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) {
                    return Optional.empty();
                }
                return Optional.of(mapUser(rs));
            }
        } catch (SQLException e) {
            throw new DatabaseException("Eroare la citirea utilizatorului cu id=" + id, e);
        }
    }

    @Override
    public Optional<User> findByUsername(String username) {
        Objects.requireNonNull(username, "username");
        Connection conn = database.connection();
        try (PreparedStatement ps = conn.prepareStatement(SELECT_BY_USERNAME_SQL)) {
            ps.setString(1, username.trim());
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) {
                    return Optional.empty();
                }
                return Optional.of(mapUser(rs));
            }
        } catch (SQLException e) {
            throw new DatabaseException("Eroare la citirea utilizatorului " + username, e);
        }
    }

    @Override
    public List<User> findAll() {
        Connection conn = database.connection();
        try (PreparedStatement ps = conn.prepareStatement(SELECT_ALL_SQL);
             ResultSet rs = ps.executeQuery()) {
            List<User> users = new ArrayList<>();
            while (rs.next()) {
                users.add(mapUser(rs));
            }
            return users;
        } catch (SQLException e) {
            throw new DatabaseException("Eroare la listarea utilizatorilor", e);
        }
    }

    @Override
    public User insert(User user) {
        Objects.requireNonNull(user, "user");
        Connection conn = database.connection();
        try (PreparedStatement ps = conn.prepareStatement(INSERT_SQL, Statement.RETURN_GENERATED_KEYS)) {
            ps.setString(1, user.username());
            ps.setString(2, user.passwordHash());
            ps.setString(3, user.role().name());
            ps.setInt(4, user.active() ? 1 : 0);
            ps.setString(5, user.createdAt());
            ps.executeUpdate();

            try (ResultSet keys = ps.getGeneratedKeys()) {
                if (keys.next()) {
                    return user.withId(keys.getLong(1));
                }
            }
            throw new DatabaseException("Nu s-a obținut id-ul generat pentru utilizatorul " + user.username());
        } catch (SQLException e) {
            throw new DatabaseException("Nu s-a putut insera utilizatorul " + user.username(), e);
        }
    }

    @Override
    public boolean update(User user) {
        Objects.requireNonNull(user, "user");
        Connection conn = database.connection();
        try (PreparedStatement ps = conn.prepareStatement(UPDATE_SQL)) {
            ps.setString(1, user.username());
            ps.setString(2, user.passwordHash());
            ps.setString(3, user.role().name());
            ps.setInt(4, user.active() ? 1 : 0);
            ps.setLong(5, user.id());
            return ps.executeUpdate() > 0;
        } catch (SQLException e) {
            throw new DatabaseException("Nu s-a putut actualiza utilizatorul " + user.id(), e);
        }
    }

    @Override
    public boolean updateRole(long id, Role role) {
        Objects.requireNonNull(role, "role");
        Connection conn = database.connection();
        try (PreparedStatement ps = conn.prepareStatement(UPDATE_ROLE_SQL)) {
            ps.setString(1, role.name());
            ps.setLong(2, id);
            return ps.executeUpdate() > 0;
        } catch (SQLException e) {
            throw new DatabaseException("Nu s-a putut actualiza rolul utilizatorului " + id, e);
        }
    }

    @Override
    public boolean setActive(long id, boolean active) {
        Connection conn = database.connection();
        try (PreparedStatement ps = conn.prepareStatement(UPDATE_ACTIVE_SQL)) {
            ps.setInt(1, active ? 1 : 0);
            ps.setLong(2, id);
            return ps.executeUpdate() > 0;
        } catch (SQLException e) {
            throw new DatabaseException("Nu s-a putut actualiza starea activă pentru utilizatorul " + id, e);
        }
    }

    @Override
    public boolean delete(long id) {
        Connection conn = database.connection();
        try (PreparedStatement ps = conn.prepareStatement(DELETE_BY_ID_SQL)) {
            ps.setLong(1, id);
            return ps.executeUpdate() > 0;
        } catch (SQLException e) {
            throw new DatabaseException("Nu s-a putut șterge utilizatorul " + id, e);
        }
    }

    private static User mapUser(ResultSet rs) throws SQLException {
        return new User(
                rs.getLong("id"),
                rs.getString("username"),
                rs.getString("password_hash"),
                Role.valueOf(rs.getString("role")),
                rs.getInt("active") == 1,
                rs.getString("created_at")
        );
    }
}