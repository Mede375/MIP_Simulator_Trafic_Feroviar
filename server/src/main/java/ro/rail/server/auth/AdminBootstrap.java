package ro.rail.server.auth;

import java.util.Objects;
import java.util.logging.Logger;
import ro.rail.common.model.Role;
import ro.rail.common.model.User;
import ro.rail.server.dao.UserDao;
import ro.rail.server.db.Database;

/**
 * Creează administratorul inițial la pornirea serverului.
 *
 * <ul>
 *   <li>Fără parametri: nu se face nimic și niciun utilizator existent nu este modificat.</li>
 *   <li>Cu parametri și fără niciun ADMIN în baza de date: se creează un utilizator ADMIN activ, cu parola
 *       reținută doar ca hash PBKDF2 cu salt.</li>
 *   <li>Cu parametri și cu cel puțin un ADMIN deja existent: nu se creează nimic (la pornirile următoare
 *       parametrii pot rămâne în configurare fără efect).</li>
 *   <li>Numele cerut aparține deja unui utilizator care nu e administrator: pornirea este oprită cu
 *       {@link BootstrapException}; contul existent nu este promovat și nu este modificat.</li>
 * </ul>
 *
 * Verificarea și inserarea se fac într-o singură tranzacție.
 */
public final class AdminBootstrap {

    /** Rezultatul pornirii. */
    public enum Outcome {
        /** Administratorul a fost creat acum. */
        CREATED,
        /** Nu s-au primit parametri; nimic modificat. */
        NO_PARAMETERS,
        /** Există deja un administrator; nimic modificat. */
        ADMIN_EXISTS
    }

    /** Parametri incompleți sau invalizi, ori nume deja ocupat de un cont non-admin. */
    public static final class BootstrapException extends RuntimeException {
        private static final long serialVersionUID = 1L;

        public BootstrapException(String message) {
            super(message);
        }
    }

    public static final int MIN_PASSWORD_LENGTH = 8;

    private static final Logger LOG = Logger.getLogger(AdminBootstrap.class.getName());

    private final AuthService.Transactor transactor;
    private final UserDao users;
    private final PasswordHasher hasher;

    public AdminBootstrap(Database database, UserDao users, PasswordHasher hasher) {
        this(Objects.requireNonNull(database, "database")::inTransaction, users, hasher);
    }

    public AdminBootstrap(AuthService.Transactor transactor, UserDao users, PasswordHasher hasher) {
        this.transactor = Objects.requireNonNull(transactor, "transactor");
        this.users = Objects.requireNonNull(users, "users");
        this.hasher = Objects.requireNonNull(hasher, "hasher");
    }

    /**
     * @throws BootstrapException dacă e dat doar unul dintre nume și parolă, dacă parola e prea scurtă
     *                            sau dacă numele aparține deja unui cont care nu e administrator
     */
    public Outcome ensureInitialAdmin(AdminCredentials credentials) {
        Objects.requireNonNull(credentials, "credentials");
        if (credentials.isAbsent()) {
            return Outcome.NO_PARAMETERS;
        }
        if (credentials.username() == null || credentials.password() == null) {
            throw new BootstrapException(
                    "Pentru administratorul inițial trebuie date și utilizatorul, și parola");
        }
        String username = credentials.username().trim();
        String password = credentials.password();
        if (password.length() < MIN_PASSWORD_LENGTH) {
            throw new BootstrapException(
                    "Parola administratorului trebuie să aibă cel puțin " + MIN_PASSWORD_LENGTH + " caractere");
        }
        // Hash-ul (costisitor) se calculează înainte de tranzacție.
        String hash = hasher.hash(password);

        Outcome outcome = transactor.inTransaction(() -> {
            boolean adminExists = users.findAll().stream().anyMatch(u -> u.role() == Role.ADMIN);
            if (adminExists) {
                return Outcome.ADMIN_EXISTS;
            }
            if (users.findByUsername(username).isPresent()) {
                throw new BootstrapException("Utilizatorul „" + username
                        + "” există deja și nu este administrator; alegeți alt nume pentru administratorul inițial");
            }
            users.insert(User.newUser(username, hash, Role.ADMIN));
            return Outcome.CREATED;
        });
        if (outcome == Outcome.CREATED) {
            LOG.info("Administratorul inițial „" + username + "” a fost creat");
        } else {
            LOG.info("Există deja un administrator; parametrii administratorului inițial sunt ignorați");
        }
        return outcome;
    }
}