package ro.rail.server.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import ro.rail.common.model.DayTime;
import ro.rail.common.model.RouteStop;
import ro.rail.common.model.Station;
import ro.rail.common.model.Train;
import ro.rail.server.command.CommandException;
import ro.rail.server.dao.JdbcStationDao;
import ro.rail.server.dao.JdbcTrainDao;
import ro.rail.common.protocol.ErrorCode;
import ro.rail.server.db.Database;
import ro.rail.server.db.DatabaseException;
import ro.rail.server.db.SchemaInitializer;

/** Administrarea gărilor peste SQLite real: persistență, constrângeri și protecția gărilor folosite. */
class NetworkServiceDatabaseTest {

    @TempDir
    Path dir;

    private Database db;
    private JdbcStationDao stationDao;
    private JdbcTrainDao trainDao;
    private NetworkService network;

    @BeforeEach
    void setUp() {
        db = new Database("jdbc:sqlite:" + dir.resolve("rail.db"));
        new SchemaInitializer(db).ensureSchema();
        stationDao = new JdbcStationDao(db);
        trainDao = new JdbcTrainDao(db);
        network = new NetworkService(db, stationDao, trainDao);
        network.createStation("BRV", "Brașov", 4);
        network.createStation("BUC", "București Nord", 8);
        network.createStation("CLJ", "Cluj-Napoca", 6);
        db.inTransaction(() -> {
            trainDao.insert(new Train("IR1621", null, List.of(
                    new RouteStop(1, "BRV", null, DayTime.of(8, 0)),
                    new RouteStop(2, "BUC", DayTime.of(11, 0), null))));
            return null;
        });
    }

    private List<Station> storedStations() {
        return db.inTransaction(stationDao::findAll);
    }

    @Test
    void createdStationsArePersistedAndOrderedById() {
        assertEquals(List.of("BRV", "BUC", "CLJ"), storedStations().stream().map(Station::id).toList());
        assertEquals(new Station("BUC", "București Nord", 8), network.getStation("BUC"));
        assertEquals(storedStations(), network.listStations());
    }

    @Test
    void aStationIsVisibleToAFreshDatabaseHandle() {
        Database other = new Database(db.url());

        assertEquals(3, other.inTransaction(() -> new JdbcStationDao(other).findAll()).size());
    }

    @Test
    void duplicatesAreRejectedAndNothingIsAdded() {
        assertEquals(ErrorCode.VALIDATION, assertThrows(CommandException.class,
                () -> network.createStation("BRV", "Alt nume", 2)).code());
        assertEquals(ErrorCode.VALIDATION, assertThrows(CommandException.class,
                () -> network.createStation("PLO", "BRAȘOV", 2)).code());

        assertEquals(3, storedStations().size());
    }

    @Test
    void invalidPlatformsNeverReachTheDatabase() {
        assertThrows(IllegalArgumentException.class, () -> network.createStation("PLO", "Ploiești", 0));
        assertThrows(IllegalArgumentException.class, () -> network.updateStation("BRV", null, 0));

        assertEquals(3, storedStations().size());
        assertEquals(4, network.getStation("BRV").platforms());
    }

    @Test
    void anUpdateIsPersisted() {
        network.updateStation("BRV", "Brașov Centru", 9);

        assertEquals(new Station("BRV", "Brașov Centru", 9), network.getStation("BRV"));
        Database other = new Database(db.url());
        assertEquals(new Station("BRV", "Brașov Centru", 9),
                other.inTransaction(() -> new JdbcStationDao(other).findById("BRV")).orElseThrow());
    }

    @Test
    void aStationUsedInARouteCannotBeDeletedAndStaysInTheDatabase() {
        CommandException e = assertThrows(CommandException.class, () -> network.deleteStation("BUC"));

        assertEquals(ErrorCode.VALIDATION, e.code());
        assertTrue(e.getMessage().contains("IR1621"));
        assertEquals(3, storedStations().size());
    }

    @Test
    void theDatabaseItselfAlsoRefusesToDeleteAUsedStation() {
        assertThrows(DatabaseException.class, () -> db.inTransaction(() -> stationDao.delete("BRV")));

        assertEquals(3, storedStations().size());
    }

    @Test
    void anUnusedStationIsDeletedForGood() {
        network.deleteStation("CLJ");

        assertEquals(List.of("BRV", "BUC"), storedStations().stream().map(Station::id).toList());
        assertEquals(ErrorCode.NOT_FOUND, assertThrows(CommandException.class,
                () -> network.getStation("CLJ")).code());
    }

    @Test
    void deletingTheRouteReleasesTheStations() {
        db.inTransaction(() -> trainDao.delete("IR1621"));

        network.deleteStation("BRV");
        network.deleteStation("BUC");

        assertEquals(List.of("CLJ"), storedStations().stream().map(Station::id).toList());
    }
}