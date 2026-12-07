package ro.rail.server.db;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Objects;
import java.util.concurrent.Callable;

/**
 * Conexiuni JDBC și tranzacții. Orice acces la date se face în {@link #inTransaction(Callable)}:
 * dacă lucrarea se termină normal se face commit, la orice excepție se face rollback.
 *
 * <p>Fiecare conexiune se deschide cu {@code PRAGMA foreign_keys = ON}, pentru că SQLite
 * nu verifică cheile externe decât dacă i se cere, conexiune cu conexiune.
 *
 * <p>Conexiunea tranzacției curente este legată de firul care a pornit-o; DAO-urile o obțin
 * prin {@link #connection()}. Fiecare client al serverului rulează pe firul lui, deci tranzacțiile
 * nu se amestecă.
 */
public final class Database {

    private final String url;
    private final ThreadLocal<Connection> current = new ThreadLocal<>();

    /** @param url de exemplu {@code jdbc:sqlite:rail.db} */
    public Database(String url) {
        this.url = Objects.requireNonNull(url, "url");
    }

    public String url() {
        return url;
    }

    /**
     * Rulează {@code work} într-o tranzacție.
     * <ul>
     *   <li>Succes: commit, se întoarce rezultatul.</li>
     *   <li>Orice excepție (RuntimeException, excepție verificată sau Error): rollback complet.
     *       Excepțiile necontrolate se propagă neschimbate; {@link SQLException} și celelalte
     *       excepții verificate se întorc ca {@link DatabaseException}.</li>
     *   <li>Apel imbricat (din interiorul altei tranzacții pe același fir): se alătură tranzacției
     *       exterioare, care decide commit sau rollback pentru tot.</li>
     * </ul>
     */
    public <T> T inTransaction(Callable<T> work) {
        Objects.requireNonNull(work, "work");
        if (current.get() != null) {
            return callJoined(work);
        }
        Connection connection = open();
        try {
            connection.setAutoCommit(false);
            current.set(connection);
            T result = work.call();
            connection.commit();
            return result;
        } catch (Throwable t) {
            rollbackQuietly(connection, t);
            throw asUnchecked(t);
        } finally {
            current.remove();
            closeQuietly(connection);
        }
    }

    /**
     * Conexiunea tranzacției curente, pentru DAO-uri.
     *
     * @throws IllegalStateException dacă nu se rulează în {@link #inTransaction(Callable)}
     */
    public Connection connection() {
        Connection connection = current.get();
        if (connection == null) {
            throw new IllegalStateException("Accesul la baza de date se face doar în inTransaction(...)");
        }
        return connection;
    }

    private <T> T callJoined(Callable<T> work) {
        try {
            return work.call();
        } catch (Throwable t) {
            throw asUnchecked(t);
        }
    }

    private Connection open() {
        Connection connection = null;
        try {
            connection = DriverManager.getConnection(url);
            // Înainte de setAutoCommit(false): PRAGMA foreign_keys nu are efect în mijlocul unei tranzacții.
            try (Statement st = connection.createStatement()) {
                st.execute("PRAGMA foreign_keys = ON");
            }
            return connection;
        } catch (SQLException e) {
            closeQuietly(connection);
            throw new DatabaseException("Nu s-a putut deschide conexiunea la " + url, e);
        }
    }

    private static RuntimeException asUnchecked(Throwable t) {
        if (t instanceof RuntimeException e) {
            return e;
        }
        if (t instanceof Error e) {
            throw e;
        }
        if (t instanceof InterruptedException) {
            Thread.currentThread().interrupt();
        }
        return new DatabaseException("Operația cu baza de date a eșuat: " + t.getMessage(), t);
    }

    private static void rollbackQuietly(Connection connection, Throwable original) {
        try {
            connection.rollback();
        } catch (SQLException e) {
            original.addSuppressed(e);
        }
    }

    private static void closeQuietly(Connection connection) {
        if (connection == null) {
            return;
        }
        try {
            connection.close();
        } catch (SQLException ignored) {
            // conexiunea se închide oricum; nu mascăm eroarea reală
        }
    }
}