package ro.rail.server.db;

/**
 * Eroare de acces la baza de date (SQL, conexiune, commit). Serverul o transformă în codul {@code DB_ERROR}.
 */
public class DatabaseException extends RuntimeException {

    public DatabaseException(String message) {
        super(message);
    }

    public DatabaseException(String message, Throwable cause) {
        super(message, cause);
    }
}