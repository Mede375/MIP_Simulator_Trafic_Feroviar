package ro.rail.server.auth;

import java.security.SecureRandom;
import java.util.Base64;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import ro.rail.common.model.User;
import ro.rail.server.command.SessionValidator;

/**
 * Sesiunile active, în memorie, indexate după token. Tokenul are 256 de biți aleatori (SecureRandom),
 * deci nu poate fi ghicit. Clasa este sigură la acces concurent.
 */
public final class SessionManager implements SessionValidator {

    private static final int TOKEN_BYTES = 32;

    private final SecureRandom random = new SecureRandom();
    private final ConcurrentHashMap<String, Session> sessions = new ConcurrentHashMap<>();

    /** Creează o sesiune nouă pentru utilizator, cu un token unic. */
    public Session create(User user) {
        Objects.requireNonNull(user, "user");
        while (true) {
            Session session = Session.of(newToken(), user);
            if (sessions.putIfAbsent(session.token(), session) == null) {
                return session;
            }
        }
    }

    @Override
    public Optional<Session> find(String token) {
        if (token == null) {
            return Optional.empty();
        }
        return Optional.ofNullable(sessions.get(token));
    }

    @Override
    public boolean isValid(String token) {
        return find(token).isPresent();
    }

    /** Încheie sesiunea; un token necunoscut, gol sau deja invalidat nu este o eroare. */
    @Override
    public void invalidate(String token) {
        if (token != null) {
            sessions.remove(token);
        }
    }

    /** Încheie toate sesiunile unui utilizator (de exemplu după dezactivare); întoarce câte au fost. */
    public int invalidateUser(long userId) {
        AtomicInteger removed = new AtomicInteger();
        sessions.values().removeIf(s -> {
            boolean mine = s.userId() == userId;
            if (mine) {
                removed.incrementAndGet();
            }
            return mine;
        });
        return removed.get();
    }

    public int activeCount() {
        return sessions.size();
    }

    private String newToken() {
        byte[] bytes = new byte[TOKEN_BYTES];
        random.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }
}