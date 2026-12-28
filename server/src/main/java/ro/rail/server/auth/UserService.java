package ro.rail.server.auth;

import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.regex.Pattern;
import ro.rail.common.model.Role;
import ro.rail.common.model.User;
import ro.rail.server.command.CommandException;
import ro.rail.server.dao.UserDao;
import ro.rail.server.db.Database;

/**
 * Administrarea conturilor: listare, creare, schimbarea rolului, dezactivare/reactivare și resetarea parolei.
 * Fiecare operație rulează într-o singură tranzacție. Permisiunea (doar ADMIN) o verifică dispecerul.
 *
 * <p>Conturile nu se șterg: un utilizator care a introdus întârzieri apare în jurnalul lor ({@code delay_event}),
 * deci se dezactivează. De aceea serviciul nu are operație de ștergere, iar protocolul nici nu are
 * {@code DELETE_USER}. Un cont dezactivat nu se mai poate autentifica, iar sesiunile lui active se închid.
 *
 * <p>Protecții: un administrator nu își poate dezactiva contul și nu își poate schimba rolul, iar ultimul
 * administrator activ nu poate fi dezactivat sau retrogradat (altfel nu ar mai putea nimeni administra
 * sistemul). Schimbarea rolului, dezactivarea și resetarea parolei închid sesiunile utilizatorului țintă,
 * fiindcă rolul stă în sesiune și ar rămâne vechi.
 */
public final class UserService {

    public static final int MIN_PASSWORD_LENGTH = AdminBootstrap.MIN_PASSWORD_LENGTH;

    private static final Pattern USERNAME = Pattern.compile("^[A-Za-z0-9._-]{3,32}$");

    private final AuthService.Transactor transactor;
    private final UserDao users;
    private final PasswordHasher hasher;
    private final SessionManager sessions;

    public UserService(Database database, UserDao users, PasswordHasher hasher, SessionManager sessions) {
        this(Objects.requireNonNull(database, "database")::inTransaction, users, hasher, sessions);
    }

    public UserService(AuthService.Transactor transactor, UserDao users, PasswordHasher hasher,
                       SessionManager sessions) {
        this.transactor = Objects.requireNonNull(transactor, "transactor");
        this.users = Objects.requireNonNull(users, "users");
        this.hasher = Objects.requireNonNull(hasher, "hasher");
        this.sessions = Objects.requireNonNull(sessions, "sessions");
    }

    /** Toți utilizatorii, ordonați după id. */
    public List<User> listUsers() {
        return transactor.inTransaction(() -> users.findAll().stream()
                .sorted(Comparator.comparingLong(User::id))
                .toList());
    }

    /**
     * Creează un cont activ.
     *
     * @throws CommandException VALIDATION dacă numele nu are 3-32 de caractere (litere, cifre, {@code . _ -}),
     *                          parola are sub 8 caractere, rolul lipsește sau numele e deja luat (fără a ține
     *                          cont de majuscule)
     */
    public User createUser(String username, String password, Role role) {
        String name = username == null ? "" : username.trim();
        if (!USERNAME.matcher(name).matches()) {
            throw CommandException.validation(
                    "Numele de utilizator trebuie să aibă 3-32 de caractere: litere, cifre, punct, minus sau _");
        }
        requirePassword(password);
        if (role == null) {
            throw CommandException.validation("Rolul este obligatoriu (ADMIN, OPERATOR sau VIEWER)");
        }
        String hash = hasher.hash(password); // costisitor: înainte de tranzacție
        return transactor.inTransaction(() -> {
            boolean taken = users.findAll().stream().anyMatch(u -> u.username().equalsIgnoreCase(name));
            if (taken) {
                throw CommandException.validation("Numele de utilizator " + name + " este deja folosit");
            }
            return users.insert(User.newUser(name, hash, role));
        });
    }

    /**
     * Schimbă rolul, starea (activ/dezactivat) și/sau parola unui cont; câmpurile {@code null} rămân
     * neschimbate.
     *
     * @param actorId id-ul administratorului care face schimbarea
     * @throws CommandException NOT_FOUND dacă utilizatorul nu există; VALIDATION dacă nu se cere nicio modificare,
     *                          parola e prea scurtă, administratorul își dezactivează contul sau își schimbă
     *                          rolul, ori s-ar rămâne fără administrator activ
     */
    public User updateUser(long actorId, long id, Role role, Boolean active, String password) {
        if (role == null && active == null && password == null) {
            throw CommandException.validation("Nu s-a cerut nicio modificare: dați rolul, starea și/sau parola");
        }
        if (password != null) {
            requirePassword(password);
        }
        String newHash = password == null ? null : hasher.hash(password);

        User[] before = new User[1];
        User updated = transactor.inTransaction(() -> {
            User current = users.findById(id)
                    .orElseThrow(() -> CommandException.notFound("Utilizatorul " + id + " nu există"));
            before[0] = current;
            Role newRole = role == null ? current.role() : role;
            boolean newActive = active == null ? current.active() : active;

            if (id == actorId && (!newActive || newRole != current.role())) {
                throw CommandException.validation(
                        "Nu îți poți dezactiva propriul cont și nu îți poți schimba propriul rol");
            }
            boolean losesAdmin = current.role() == Role.ADMIN && current.active()
                    && (newRole != Role.ADMIN || !newActive);
            if (losesAdmin && activeAdminsExcept(id) == 0) {
                throw CommandException.validation("Nu poate fi dezactivat sau retrogradat ultimul administrator activ");
            }

            User next = new User(current.id(), current.username(),
                    newHash == null ? current.passwordHash() : newHash,
                    newRole, newActive, current.createdAt());
            if (!users.update(next)) {
                throw CommandException.notFound("Utilizatorul " + id + " nu există");
            }
            return next;
        });

        boolean sessionRelevant = before[0].role() != updated.role() || before[0].active() != updated.active()
                || newHash != null;
        if (sessionRelevant && id != actorId) {
            sessions.invalidateUser(id);
        }
        return updated;
    }

    private long activeAdminsExcept(long id) {
        return users.findAll().stream()
                .filter(u -> u.id() != id && u.role() == Role.ADMIN && u.active())
                .count();
    }

    private static void requirePassword(String password) {
        if (password == null || password.length() < MIN_PASSWORD_LENGTH) {
            throw CommandException.validation("Parola trebuie să aibă cel puțin " + MIN_PASSWORD_LENGTH + " caractere");
        }
    }
}