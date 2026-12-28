package ro.rail.server.command;

/**
 * Ce are nevoie {@link CommandDispatcher} de la sesiuni. Implementarea reală (SessionManager, T14)
 * creează tokenul la LOGIN; dispatcherul doar îl verifică și îl invalidează la deconectare.
 * Trebuie să fie sigură la accesul concurent.
 */
public interface SessionValidator {

    /** @return {@code true} dacă tokenul aparține unei sesiuni active */
    boolean isValid(String token);

    /** Închide sesiunea; un token necunoscut sau deja invalidat nu este o eroare. */
    void invalidate(String token);
}