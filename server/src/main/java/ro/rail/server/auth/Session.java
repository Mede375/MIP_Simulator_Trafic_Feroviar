package ro.rail.server.auth;

import java.util.Objects;
import ro.rail.common.model.Role;
import ro.rail.common.model.User;

/**
 * Sesiunea unui utilizator autentificat, ținută în memorie de server (nu se persistă).
 * Păstrează doar ce trebuie verificărilor: tokenul, identitatea și rolul, fără hash-ul parolei.
 */
public record Session(String token, long userId, String username, Role role) {

    public Session {
        if (token == null || token.isBlank()) {
            throw new IllegalArgumentException("Tokenul sesiunii nu poate fi gol");
        }
        if (username == null || username.isBlank()) {
            throw new IllegalArgumentException("Username-ul sesiunii nu poate fi gol");
        }
        Objects.requireNonNull(role, "role");
    }

    public static Session of(String token, User user) {
        Objects.requireNonNull(user, "user");
        return new Session(token, user.id(), user.username(), user.role());
    }
}