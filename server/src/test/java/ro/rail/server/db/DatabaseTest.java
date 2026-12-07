package ro.rail.server.db;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class DatabaseTest {

    @TempDir
    Path dir;

    private Database db;

    @BeforeEach
    void setUp() {
        db = new Database("jdbc:sqlite:" + dir.resolve("test.db"));
        exec("CREATE TABLE item (id INTEGER PRIMARY KEY, name TEXT NOT NULL)");
    }

    private void exec(String sql) {
        db.inTransaction(() -> {
            try (Statement st = db.connection().createStatement()) {
                st.execute(sql);
            }
            return null;
        });
    }

    private int count() {
        return db.inTransaction(() -> {
            try (Statement st = db.connection().createStatement();
                 ResultSet rs = st.executeQuery("SELECT COUNT(*) FROM item")) {
                rs.next();
                return rs.getInt(1);
            }
        });
    }

    @Test
    void commitsOnSuccess() {
        exec("INSERT INTO item (name) VALUES ('a')");
        assertEquals(1, count());
    }

    @Test
    void returnsTheResultOfTheWork() {
        assertEquals("ok", db.inTransaction(() -> "ok"));
    }

    @Test
    void rollsBackOnRuntimeExceptionAndRethrowsIt() {
        IllegalStateException boom = new IllegalStateException("boom");
        IllegalStateException thrown = assertThrows(IllegalStateException.class, () ->
                db.inTransaction(() -> {
                    try (Statement st = db.connection().createStatement()) {
                        st.execute("INSERT INTO item (name) VALUES ('a')");
                    }
                    throw boom;
                }));
        assertSame(boom, thrown);
        assertEquals(0, count());
    }

    @Test
    void rollsBackOnCheckedException() {
        DatabaseException e = assertThrows(DatabaseException.class, () ->
                db.inTransaction(() -> {
                    try (Statement st = db.connection().createStatement()) {
                        st.execute("INSERT INTO item (name) VALUES ('a')");
                    }
                    throw new Exception("verificata");
                }));
        assertEquals("verificata", e.getCause().getMessage());
        assertEquals(0, count());
    }

    @Test
    void sqlErrorRollsBackEarlierWritesFromTheSameTransaction() {
        DatabaseException e = assertThrows(DatabaseException.class, () ->
                db.inTransaction(() -> {
                    try (Statement st = db.connection().createStatement()) {
                        st.execute("INSERT INTO item (name) VALUES ('valid')");
                        st.execute("INSERT INTO item (name) VALUES (NULL)");
                    }
                    return null;
                }));
        assertTrue(e.getCause() instanceof SQLException);
        assertEquals(0, count());
    }

    @Test
    void nestedCallJoinsTheOuterTransaction() {
        assertThrows(IllegalStateException.class, () ->
                db.inTransaction(() -> {
                    exec("INSERT INTO item (name) VALUES ('outer')");
                    db.inTransaction(() -> {
                        exec("INSERT INTO item (name) VALUES ('inner')");
                        return null;
                    });
                    throw new IllegalStateException("eșec după ambele scrieri");
                }));
        assertEquals(0, count());
    }

    @Test
    void nestedCallsCommitTogetherOnSuccess() {
        db.inTransaction(() -> {
            exec("INSERT INTO item (name) VALUES ('outer')");
            exec("INSERT INTO item (name) VALUES ('inner')");
            return null;
        });
        assertEquals(2, count());
    }

    @Test
    void connectionIsOnlyAvailableInsideATransaction() {
        assertThrows(IllegalStateException.class, () -> db.connection());
        db.inTransaction(() -> {
            assertTrue(db.connection() != null);
            return null;
        });
        assertThrows(IllegalStateException.class, () -> db.connection());
    }

    @Test
    void foreignKeysAreEnabledOnEveryConnection() {
        for (int i = 0; i < 2; i++) {
            int enabled = db.inTransaction(() -> {
                try (Statement st = db.connection().createStatement();
                     ResultSet rs = st.executeQuery("PRAGMA foreign_keys")) {
                    rs.next();
                    return rs.getInt(1);
                }
            });
            assertEquals(1, enabled);
        }
    }

    @Test
    void failureAfterRollbackLeavesDatabaseUsable() {
        assertThrows(DatabaseException.class, () -> exec("INSERT INTO item (name) VALUES (NULL)"));
        exec("INSERT INTO item (name) VALUES ('dupa eroare')");
        assertEquals(1, count());
    }
}