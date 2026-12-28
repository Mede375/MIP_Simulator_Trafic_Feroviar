package ro.rail.server.command;

import java.util.Optional;
import ro.rail.server.auth.Session;

/**
 * Ce are nevoie {@link CommandDispatcher} de la sesiuni. Implementarea reală este
 * {@link ro.rail.server.auth.SessionManager}: creează tokenul la LOGIN, dispatcherul doar îl verifică și
 * îl invalidează la deconectare. Trebuie să fie sigură la accesul concurent.
 */
public interface SessionValidator {

    /** @return {@code true} dacă tokenul aparține unei sesiuni active */
    boolean isValid(String token);

    /** Închide sesiunea; un token necunoscut sau deja invalidat nu este o eroare. */
    void invalidate(String token);

    /**
     * Sesiunea tokenului, dacă este activă. Fără această metodă dispatcherul nu poate verifica permisiunile
     * (vezi {@link CommandDispatcher#CommandDispatcher(SessionValidator, ro.rail.server.auth.AuthorizationService)}).
     */
    default Optional<Session> find(String token) {
        return Optional.empty();
    }
}