package ro.rail.common.model;

import java.time.Instant;
import java.util.Objects;

/**
 * Utilizator autentificabil al sistemului. Parola nu se păstrează niciodată în clar,
 * ci doar sub formă de hash (ex. {@code pbkdf2$...}).
 */
public record User(
        long id,
        String username,
        String passwordHash,
        Role role,
        boolean active,
        String createdAt
) {

    public User {
        if (id < 0) {
            throw new IllegalArgumentException("Id-ul utilizatorului nu poate fi negativ: " + id);
        }
        if (username == null || username.isBlank()) {
            throw new IllegalArgumentException("Username-ul nu poate fi gol");
        }
        if (passwordHash == null || passwordHash.isBlank()) {
            throw new IllegalArgumentException("Hash-ul parolei nu poate fi gol");
        }
        Objects.requireNonNull(role, "role");
        if (createdAt == null || createdAt.isBlank()) {
            throw new IllegalArgumentException("Data creării (createdAt) nu poate fi goală");
        }
        username = username.trim();
        passwordHash = passwordHash.trim();
        createdAt = createdAt.trim();
    }

    /** Constructor comod pentru un utilizator nou (fără id alocat încă, activ, creat acum). */
    public static User newUser(String username, String passwordHash, Role role) {
        return new User(0L, username, passwordHash, role, true, Instant.now().toString());
    }

    public User withActive(boolean newActive) {
        return new User(id, username, passwordHash, role, newActive, createdAt);
    }

    public User withRole(Role newRole) {
        return new User(id, username, passwordHash, newRole, active, createdAt);
    }

    public User withId(long assignedId) {
        return new User(assignedId, username, passwordHash, role, active, createdAt);
    }
}