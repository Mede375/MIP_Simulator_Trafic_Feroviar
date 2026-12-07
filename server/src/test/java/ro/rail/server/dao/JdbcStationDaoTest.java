package ro.rail.server.dao;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.sql.Statement;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import ro.rail.common.model.Station;
import ro.rail.server.db.Database;
import ro.rail.server.db.DatabaseException;
import ro.rail.server.db.SchemaInitializer;

class JdbcStationDaoTest {

    @TempDir
    Path dir;

    private Database db;
    private StationDao dao;

    @BeforeEach
    void setUp() {
        db = new Database("jdbc:sqlite:" + dir.resolve("rail.db"));
        new SchemaInitializer(db).ensureSchema();
        dao = new JdbcStationDao(db);
    }

    @Test
    void insertAndFindByIdAndFindAll() {
        db.inTransaction(() -> {
            dao.insert(new Station("BUC", "București Nord", 8));
            dao.insert(new Station("BRV", "Brașov", 4));
            return null;
        });

        Optional<Station> found = db.inTransaction(() -> dao.findById("BRV"));
        assertTrue(found.isPresent());
        assertEquals("BRV", found.get().id());
        assertEquals("Brașov", found.get().name());
        assertEquals(4, found.get().platforms());
        assertEquals(4, found.get().capacity());

        assertTrue(db.inTransaction(() -> dao.findById("INEXISTENT")).isEmpty());

        List<Station> all = db.inTransaction(() -> dao.findAll());
        assertEquals(List.of("BRV", "BUC"), all.stream().map(Station::id).toList());
    }

    @Test
    void insertRejectsDuplicateIdOrDuplicateNameWithDatabaseException() {
        db.inTransaction(() -> {
            dao.insert(new Station("BRV", "Brașov", 4));
            return null;
        });

        assertThrows(DatabaseException.class, () -> db.inTransaction(() -> {
            dao.insert(new Station("BRV", "Alt nume", 2));
            return null;
        }));

        assertThrows(DatabaseException.class, () -> db.inTransaction(() -> {
            dao.insert(new Station("BVC", "Brașov", 2));
            return null;
        }));

        List<Station> remaining = db.inTransaction(() -> dao.findAll());
        assertEquals(1, remaining.size());
    }

    @Test
    void updateModifiesExistingStationAndReturnsFalseWhenMissing() {
        db.inTransaction(() -> {
            dao.insert(new Station("BRV", "Brașov", 4));
            return null;
        });

        boolean updated = db.inTransaction(() -> dao.update(new Station("BRV", "Brașov Central", 6)));
        assertTrue(updated);

        Optional<Station> afterUpdate = db.inTransaction(() -> dao.findById("BRV"));
        assertTrue(afterUpdate.isPresent());
        assertEquals("Brașov Central", afterUpdate.get().name());
        assertEquals(6, afterUpdate.get().platforms());

        boolean missingUpdate = db.inTransaction(() -> dao.update(new Station("CLJ", "Cluj-Napoca", 5)));
        assertFalse(missingUpdate);
    }

    @Test
    void deleteRemovesExistingStationAndReturnsFalseWhenMissing() {
        db.inTransaction(() -> {
            dao.insert(new Station("BRV", "Brașov", 4));
            return null;
        });

        assertTrue(db.inTransaction(() -> dao.delete("BRV")));
        assertTrue(db.inTransaction(() -> dao.findById("BRV").isEmpty()));
        assertFalse(db.inTransaction(() -> dao.delete("BRV")));
    }

    @Test
    void deleteFailsWhenStationIsReferencedByRouteStop() {
        db.inTransaction(() -> {
            dao.insert(new Station("BRV", "Brașov", 4));
            dao.insert(new Station("BUC", "București", 6));
            try (Statement st = db.connection().createStatement()) {
                st.execute("INSERT INTO train (id, name) VALUES ('IR1621', 'IR 1621')");
                st.execute("INSERT INTO route_stop (train_id, seq, station_id, planned_arrival, planned_departure) "
                        + "VALUES ('IR1621', 1, 'BRV', NULL, 480)");
                st.execute("INSERT INTO route_stop (train_id, seq, station_id, planned_arrival, planned_departure) "
                        + "VALUES ('IR1621', 2, 'BUC', 630, NULL)");
            }
            return null;
        });

        assertThrows(DatabaseException.class, () -> db.inTransaction(() -> dao.delete("BRV")));
        assertTrue(db.inTransaction(() -> dao.findById("BRV").isPresent()));
    }

    @Test
    void callingOutsideTransactionThrowsIllegalStateException() {
        assertThrows(IllegalStateException.class, () -> dao.findAll());
    }
}