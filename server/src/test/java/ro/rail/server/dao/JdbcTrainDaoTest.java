package ro.rail.server.dao;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import ro.rail.common.model.DayTime;
import ro.rail.common.model.RouteStop;
import ro.rail.common.model.Station;
import ro.rail.common.model.Train;
import ro.rail.server.db.Database;
import ro.rail.server.db.DatabaseException;
import ro.rail.server.db.SchemaInitializer;

class JdbcTrainDaoTest {

    @TempDir
    Path dir;

    private Database db;
    private StationDao stationDao;
    private TrainDao trainDao;

    @BeforeEach
    void setUp() {
        db = new Database("jdbc:sqlite:" + dir.resolve("rail.db"));
        new SchemaInitializer(db).ensureSchema();
        stationDao = new JdbcStationDao(db);
        trainDao = new JdbcTrainDao(db);

        db.inTransaction(() -> {
            stationDao.insert(new Station("BRV", "Brașov", 4));
            stationDao.insert(new Station("PRE", "Predeal", 3));
            stationDao.insert(new Station("BUC", "București Nord", 8));
            return null;
        });
    }

    private static Train sampleTrain(String id, String name, DayTime depBrv, DayTime arrBuc) {
        return new Train(id, name, List.of(
                new RouteStop(1, "BRV", null, depBrv),
                new RouteStop(2, "PRE", depBrv.plus(25), depBrv.plus(28)),
                new RouteStop(3, "BUC", arrBuc, null)
        ));
    }

    @Test
    void insertAndFindByIdPreservesOrderAndNullTimes() {
        Train train = sampleTrain("IR1621", "IR 1621", DayTime.of(8, 0), DayTime.of(10, 30));
        db.inTransaction(() -> {
            trainDao.insert(train);
            return null;
        });

        Optional<Train> loaded = db.inTransaction(() -> trainDao.findById("IR1621"));
        assertTrue(loaded.isPresent());
        assertEquals("IR1621", loaded.get().id());
        assertEquals("IR 1621", loaded.get().name());
        assertEquals(3, loaded.get().stops().size());

        RouteStop first = loaded.get().stopAt(1);
        assertNull(first.arrival());
        assertEquals(DayTime.of(8, 0), first.departure());

        RouteStop middle = loaded.get().stopAt(2);
        assertEquals("PRE", middle.stationId());
        assertEquals(DayTime.of(8, 25), middle.arrival());
        assertEquals(DayTime.of(8, 28), middle.departure());

        RouteStop last = loaded.get().stopAt(3);
        assertEquals(DayTime.of(10, 30), last.arrival());
        assertNull(last.departure());
    }

    @Test
    void findAllReturnsSortedTrainsWithOrderedStops() {
        db.inTransaction(() -> {
            trainDao.insert(sampleTrain("R3002", "R 3002", DayTime.of(9, 0), DayTime.of(11, 40)));
            trainDao.insert(sampleTrain("IR1501", "IR 1501", DayTime.of(7, 0), DayTime.of(9, 30)));
            return null;
        });

        List<Train> all = db.inTransaction(() -> trainDao.findAll());
        assertEquals(List.of("IR1501", "R3002"), all.stream().map(Train::id).toList());
        assertEquals(List.of(1, 2, 3), all.get(0).stops().stream().map(RouteStop::seq).toList());
    }

    @Test
    void insertRejectsUnknownStationWithDatabaseException() {
        Train invalidRef = new Train("IR999", "IR 999", List.of(
                new RouteStop(1, "BRV", null, DayTime.of(8, 0)),
                new RouteStop(2, "NOPE", DayTime.of(9, 0), null)
        ));

        assertThrows(DatabaseException.class, () -> db.inTransaction(() -> {
            trainDao.insert(invalidRef);
            return null;
        }));
        assertTrue(db.inTransaction(() -> trainDao.findById("IR999").isEmpty()));
    }

    @Test
    void updateReplacesStopsAndReturnsFalseWhenMissing() {
        db.inTransaction(() -> {
            trainDao.insert(sampleTrain("IR1621", "IR 1621", DayTime.of(8, 0), DayTime.of(10, 30)));
            return null;
        });

        Train shorterRoute = new Train("IR1621", "IR 1621 Direct", List.of(
                new RouteStop(1, "BRV", null, DayTime.of(8, 15)),
                new RouteStop(2, "BUC", DayTime.of(10, 15), null)
        ));

        assertTrue(db.inTransaction(() -> trainDao.update(shorterRoute)));

        Optional<Train> updated = db.inTransaction(() -> trainDao.findById("IR1621"));
        assertTrue(updated.isPresent());
        assertEquals("IR 1621 Direct", updated.get().name());
        assertEquals(2, updated.get().stops().size());
        assertEquals("BRV", updated.get().stopAt(1).stationId());
        assertEquals("BUC", updated.get().stopAt(2).stationId());

        assertFalse(db.inTransaction(() -> trainDao.update(
                sampleTrain("MISSING", "Lipsă", DayTime.of(6, 0), DayTime.of(8, 0)))));
    }

    @Test
    void deleteRemovesTrainAndReturnsFalseWhenMissing() {
        db.inTransaction(() -> {
            trainDao.insert(sampleTrain("IR1621", "IR 1621", DayTime.of(8, 0), DayTime.of(10, 30)));
            return null;
        });

        assertTrue(db.inTransaction(() -> trainDao.delete("IR1621")));
        assertTrue(db.inTransaction(() -> trainDao.findById("IR1621").isEmpty()));
        assertFalse(db.inTransaction(() -> trainDao.delete("IR1621")));
    }
}