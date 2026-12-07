package ro.rail.server.db;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class SchemaInitializerTest {

    @TempDir
    Path dir;

    private Database db;

    @BeforeEach
    void setUp() {
        db = new Database("jdbc:sqlite:" + dir.resolve("rail.db"));
        new SchemaInitializer(db).ensureSchema();
    }

    // ---------- ajutoare ----------

    private void exec(String sql) {
        db.inTransaction(() -> {
            try (Statement st = db.connection().createStatement()) {
                st.execute(sql);
            }
            return null;
        });
    }

    private void assertRejected(String sql) {
        assertThrows(DatabaseException.class, () -> exec(sql), sql);
    }

    private int count(String sql) {
        return db.inTransaction(() -> {
            try (Statement st = db.connection().createStatement();
                 ResultSet rs = st.executeQuery(sql)) {
                rs.next();
                return rs.getInt(1);
            }
        });
    }

    private Set<String> names(String type) {
        return db.inTransaction(() -> {
            Set<String> result = new TreeSet<>();
            try (Statement st = db.connection().createStatement();
                 ResultSet rs = st.executeQuery(
                         "SELECT name FROM sqlite_master WHERE type = '" + type + "' AND name NOT LIKE 'sqlite_%'")) {
                while (rs.next()) {
                    result.add(rs.getString(1));
                }
            }
            return result;
        });
    }

    /** Două gări, un tren cu două opriri și o circulație, ca bază pentru testele de constrângeri. */
    private void seed() {
        exec("INSERT INTO station VALUES ('BRV', 'Brasov', 3)");
        exec("INSERT INTO station VALUES ('BUC', 'Bucuresti', 6)");
        exec("INSERT INTO train VALUES ('IR1', 'IR 1')");
        exec("INSERT INTO route_stop VALUES ('IR1', 1, 'BRV', NULL, 480)");
        exec("INSERT INTO route_stop VALUES ('IR1', 2, 'BUC', 600, NULL)");
        exec("INSERT INTO train_run (train_id, service_date) VALUES ('IR1', '2026-12-07')");
        exec("INSERT INTO run_stop (run_id, seq, delay_min, actual_departure) VALUES (1, 1, 0, 480)");
        exec("INSERT INTO app_user (username, password_hash, role, created_at) VALUES ('admin', 'h', 'ADMIN', 't')");
    }

    private static final String CONFLICT_INSERT =
            "INSERT INTO conflict (service_date, station_id, run_id, seq, capacity, wanted_arrival, "
                    + "granted_arrival, extra_delay_min, detected_at) VALUES ";

    // ---------- schema ----------

    @Test
    void createsAllNineTables() {
        assertEquals(Set.of("station", "train", "route_stop", "app_user", "train_run",
                "run_stop", "delay_event", "conflict", "app_meta"), names("table"));
    }

    @Test
    void createsTheDocumentedIndexes() {
        Set<String> indexes = names("index");
        assertTrue(indexes.contains("idx_run_stop_run"));
        assertTrue(indexes.contains("idx_conflict_date"));
        assertTrue(indexes.contains("idx_delay_event_run"));
        assertTrue(indexes.contains("idx_train_run_date"));
    }

    @Test
    void recordsSchemaVersion() {
        assertEquals(1, count("SELECT COUNT(*) FROM app_meta WHERE key = 'schema_version' AND value = '1'"));
    }

    @Test
    void ensureSchemaIsIdempotentAndKeepsExistingData() {
        seed();
        new SchemaInitializer(db).ensureSchema();
        new SchemaInitializer(db).ensureSchema();
        assertEquals(9, names("table").size());
        assertEquals(2, count("SELECT COUNT(*) FROM station"));
        assertEquals(1, count("SELECT COUNT(*) FROM app_meta WHERE key = 'schema_version'"));
    }

    @Test
    void splitStatementsIgnoresCommentsAndBlankParts() {
        assertEquals(List.of("SELECT 1", "SELECT 2"),
                SchemaInitializer.splitStatements("-- comentariu\nSELECT 1;\n\n;  SELECT 2 ;"));
    }

    // ---------- constrângeri: station, train, route_stop ----------

    @Test
    void stationConstraints() {
        seed();
        assertRejected("INSERT INTO station VALUES ('X', 'Brasov', 2)");     // nume duplicat
        assertRejected("INSERT INTO station VALUES ('BRV', 'Altul', 2)");    // id duplicat
        assertRejected("INSERT INTO station VALUES ('X', 'Y', 0)");          // platforms >= 1
    }

    @Test
    void routeStopForeignKeys() {
        seed();
        assertRejected("INSERT INTO route_stop VALUES ('NOPE', 1, 'BRV', NULL, 480)");
        assertRejected("INSERT INTO route_stop VALUES ('IR1', 3, 'NOPE', 700, NULL)");
    }

    @Test
    void routeStopChecks() {
        seed();
        exec("INSERT INTO train VALUES ('IR2', NULL)");                       // numele este opțional
        assertRejected("INSERT INTO route_stop VALUES ('IR2', 0, 'BRV', NULL, 480)");       // seq >= 1
        assertRejected("INSERT INTO route_stop VALUES ('IR2', 1, 'BRV', NULL, 1440)");      // ora <= 1439
        assertRejected("INSERT INTO route_stop VALUES ('IR2', 1, 'BRV', 500, 480)");        // sosire <= plecare
        assertRejected("INSERT INTO route_stop VALUES ('IR2', 1, 'BRV', NULL, NULL)");      // măcar o oră
        exec("INSERT INTO route_stop VALUES ('IR2', 1, 'BRV', NULL, 480)");
        exec("INSERT INTO route_stop VALUES ('IR2', 2, 'BUC', 600, NULL)");
    }

    @Test
    void routeStopUniquenessPerTrain() {
        seed();
        assertRejected("INSERT INTO route_stop VALUES ('IR1', 3, 'BRV', 700, NULL)");       // aceeași gară de două ori
        assertRejected("INSERT INTO route_stop VALUES ('IR1', 1, 'BUC', NULL, 480)");       // (train, seq) duplicat
    }

    @Test
    void stationUsedInARouteCannotBeDeleted() {
        seed();
        assertRejected("DELETE FROM station WHERE id = 'BRV'");
        assertEquals(2, count("SELECT COUNT(*) FROM station"));
    }

    // ---------- constrângeri: app_user ----------

    @Test
    void userConstraints() {
        seed();
        assertRejected("INSERT INTO app_user (username, password_hash, role, created_at) VALUES ('u', 'h', 'BOSS', 't')");
        assertRejected("INSERT INTO app_user (username, password_hash, role, active, created_at) VALUES ('u', 'h', 'VIEWER', 2, 't')");
        assertRejected("INSERT INTO app_user (username, password_hash, role, created_at) VALUES ('admin', 'h', 'VIEWER', 't')");
        assertRejected("INSERT INTO app_user (username, password_hash, role, created_at) VALUES ('u', NULL, 'VIEWER', 't')");
        exec("INSERT INTO app_user (username, password_hash, role, created_at) VALUES ('op', 'h', 'OPERATOR', 't')");
        assertEquals(1, count("SELECT active FROM app_user WHERE username = 'op'"));          // implicit activ
    }

    // ---------- constrângeri: train_run, run_stop ----------

    @Test
    void trainRunConstraints() {
        seed();
        assertRejected("INSERT INTO train_run (train_id, service_date) VALUES ('IR1', '2026-12-07')");   // o circulație pe zi
        assertRejected("INSERT INTO train_run (train_id, service_date) VALUES ('NOPE', '2026-12-08')");  // FK
        exec("INSERT INTO train_run (train_id, service_date) VALUES ('IR1', '2026-12-08')");
    }

    @Test
    void runStopConstraints() {
        seed();
        assertRejected("INSERT INTO run_stop (run_id, seq, delay_min) VALUES (1, 2, -1)");   // întârziere >= 0
        assertRejected("INSERT INTO run_stop (run_id, seq, line_no) VALUES (1, 2, 0)");      // linia >= 1
        assertRejected("INSERT INTO run_stop (run_id, seq, actual_arrival) VALUES (1, 2, 1440)");
        assertRejected("INSERT INTO run_stop (run_id, seq) VALUES (99, 1)");                 // FK
        assertRejected("INSERT INTO run_stop (run_id, seq) VALUES (1, 1)");                  // PK duplicat
        exec("INSERT INTO run_stop (run_id, seq, line_no, actual_arrival) VALUES (1, 2, 2, 600)");
    }

    // ---------- constrângeri: conflict, delay_event ----------

    @Test
    void conflictConstraints() {
        seed();
        assertRejected(CONFLICT_INSERT + "('2026-12-07', 'BUC', 1, 2, 3, 600, 612, 10, 't')");   // granted != wanted + extra
        assertRejected(CONFLICT_INSERT + "('2026-12-07', 'BUC', 1, 2, 3, 600, 600, 0, 't')");    // extra > 0
        assertRejected(CONFLICT_INSERT + "('2026-12-07', 'BUC', 1, 2, 0, 600, 612, 12, 't')");   // capacity >= 1
        assertRejected(CONFLICT_INSERT + "('2026-12-07', 'NOPE', 1, 2, 3, 600, 612, 12, 't')");  // FK gară
        assertRejected(CONFLICT_INSERT + "('2026-12-07', 'BUC', 99, 2, 3, 600, 612, 12, 't')");  // FK circulație
        exec(CONFLICT_INSERT + "('2026-12-07', 'BUC', 1, 2, 3, 600, 612, 12, 't')");
    }

    @Test
    void delayEventConstraints() {
        seed();
        assertRejected("INSERT INTO delay_event (run_id, seq, minutes, kind, created_at) VALUES (1, 1, 5, 'ALTCEVA', 't')");
        assertRejected("INSERT INTO delay_event (run_id, seq, minutes, kind, created_at) VALUES (1, 1, 0, 'MANUAL', 't')");
        assertRejected("INSERT INTO delay_event (run_id, seq, minutes, kind, created_at) VALUES (99, 1, 5, 'MANUAL', 't')");
        assertRejected("INSERT INTO delay_event (run_id, seq, minutes, kind, user_id, created_at) VALUES (1, 1, 5, 'MANUAL', 99, 't')");
        exec("INSERT INTO delay_event (run_id, seq, minutes, kind, user_id, created_at) VALUES (1, 1, 5, 'MANUAL', 1, 't')");
    }

    // ---------- reguli de ștergere ----------

    @Test
    void userWithDelaysCannotBeDeleted() {
        seed();
        exec("INSERT INTO delay_event (run_id, seq, minutes, kind, user_id, created_at) VALUES (1, 1, 5, 'MANUAL', 1, 't')");
        assertRejected("DELETE FROM app_user WHERE id = 1");
        assertEquals(1, count("SELECT COUNT(*) FROM app_user WHERE id = 1"));
    }

    @Test
    void deletingAConflictKeepsTheDelayEventButClearsTheLink() {
        seed();
        exec(CONFLICT_INSERT + "('2026-12-07', 'BUC', 1, 2, 3, 600, 612, 12, 't')");
        exec("INSERT INTO delay_event (run_id, seq, minutes, kind, conflict_id, created_at) VALUES (1, 2, 12, 'CONFLICT', 1, 't')");
        exec("DELETE FROM conflict WHERE id = 1");
        assertEquals(1, count("SELECT COUNT(*) FROM delay_event WHERE conflict_id IS NULL AND kind = 'CONFLICT'"));
    }

    @Test
    void deletingATrainCascadesToRoutesRunsAndTheirChildren() {
        seed();
        exec(CONFLICT_INSERT + "('2026-12-07', 'BUC', 1, 2, 3, 600, 612, 12, 't')");
        exec("INSERT INTO delay_event (run_id, seq, minutes, kind, user_id, created_at) VALUES (1, 1, 5, 'MANUAL', 1, 't')");
        exec("DELETE FROM train WHERE id = 'IR1'");
        assertEquals(0, count("SELECT COUNT(*) FROM route_stop"));
        assertEquals(0, count("SELECT COUNT(*) FROM train_run"));
        assertEquals(0, count("SELECT COUNT(*) FROM run_stop"));
        assertEquals(0, count("SELECT COUNT(*) FROM conflict"));
        assertEquals(0, count("SELECT COUNT(*) FROM delay_event"));
        assertEquals(2, count("SELECT COUNT(*) FROM station"));     // gările rămân
        assertEquals(1, count("SELECT COUNT(*) FROM app_user"));    // utilizatorii rămân
    }

    // ---------- tranzacție: fără stare parțială ----------

    @Test
    void failedMultiStatementWriteLeavesNothingBehind() {
        assertThrows(DatabaseException.class, () -> db.inTransaction(() -> {
            try (Statement st = db.connection().createStatement()) {
                st.execute("INSERT INTO station VALUES ('A', 'Alfa', 2)");
                st.execute("INSERT INTO station VALUES ('B', 'Beta', 0)");    // încalcă CHECK
            }
            return null;
        }));
        assertEquals(0, count("SELECT COUNT(*) FROM station"));
    }
}