package ro.rail.server.auth;

import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.Callable;
import ro.rail.common.model.User;
import ro.rail.common.protocol.ErrorCode;
import ro.rail.server.command.CommandException;
import ro.rail.server.dao.UserDao;
import ro.rail.server.db.Database;

/**
 * Autentificarea: LOGIN verifică parola față de hash-ul din baza de date și creează o sesiune,
 * LOGOUT o încheie.
 *
 * <ul>
 *   <li>Utilizator necunoscut sau parolă greșită: același răspuns ({@code AUTH_REQUIRED}, „Utilizator sau
 *       parolă incorecte”), ca să nu se poată afla ce utilizatori există. Pentru un utilizator necunoscut se
 *       face totuși o verificare de parolă, ca timpul de răspuns să nu-l trădeze.</li>
 *   <li>Cont dezactivat: nu se poate autentifica ({@code FORBIDDEN}); mesajul distinct apare doar după
 *       ce parola a fost corectă.</li>
 * </ul>
 */
public final class AuthService {

    /** Rulează o lucrare într-o tranzacție; {@code Database::inTransaction} o implementează. */
    @FunctionalInterface
    public interface Transactor {
        <T> T inTransaction(Callable<T> work);
    }

    static final String BAD_CREDENTIALS = "Utilizator sau parolă incorecte";

    private final Transactor transactor;
    private final UserDao users;
    private final PasswordHasher hasher;
    private final SessionManager sessions;
    private final String dummyHash;

    public AuthService(Database database, UserDao users, PasswordHasher hasher, SessionManager sessions) {
        this(Objects.requireNonNull(database, "database")::inTransaction, users, hasher, sessions);
    }

    public AuthService(Transactor transactor, UserDao users, PasswordHasher hasher, SessionManager sessions) {
        this.transactor = Objects.requireNonNull(transactor, "transactor");
        this.users = Objects.requireNonNull(users, "users");
        this.hasher = Objects.requireNonNull(hasher, "hasher");
        this.sessions = Objects.requireNonNull(sessions, "sessions");
        this.dummyHash = hasher.hash("parola-fictiva-pentru-timp-constant");
    }

    /** Hash-ul de stocat pentru o parolă nouă (la crearea unui utilizator). */
    public String hashPassword(String password) {
        return hasher.hash(password);
    }

    /**
     * @throws CommandException {@code VALIDATION} dacă lipsește utilizatorul sau parola, {@code AUTH_REQUIRED}
     *                          pentru credențiale greșite, {@code FORBIDDEN} pentru cont dezactivat
     */
    public Session login(String username, String password) {
        if (username == null || username.isBlank() || password == null || password.isEmpty()) {
            throw CommandException.validation("Utilizatorul și parola sunt obligatorii");
        }
        String name = username.trim();
        Optional<User> found = transactor.inTransaction(() -> users.findByUsername(name));
        if (found.isEmpty()) {
            hasher.verify(password, dummyHash);
            throw badCredentials();
        }
        User user = found.get();
        if (!hasher.verify(password, user.passwordHash())) {
            throw badCredentials();
        }
        if (!user.active()) {
            throw new CommandException(ErrorCode.FORBIDDEN, "Contul este dezactivat");
        }
        return sessions.create(user);
    }

    /** Încheie sesiunea tokenului; un token necunoscut nu este o eroare. */
    public void logout(String token) {
        sessions.invalidate(token);
    }

    private static CommandException badCredentials() {
        return new CommandException(ErrorCode.AUTH_REQUIRED, BAD_CREDENTIALS);
    }
}