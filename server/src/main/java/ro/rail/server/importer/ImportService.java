package ro.rail.server.importer;

import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import ro.rail.common.model.DayTime;
import ro.rail.common.model.RouteStop;
import ro.rail.common.model.Station;
import ro.rail.common.model.Train;
import ro.rail.common.model.TrainRun;
import ro.rail.server.dao.AppMetaDao;
import ro.rail.server.dao.StationDao;
import ro.rail.server.dao.TrainDao;
import ro.rail.server.dao.TrainRunDao;
import ro.rail.server.db.Database;
import ro.rail.server.importer.ImportBundle.StationData;
import ro.rail.server.importer.ImportBundle.StopData;
import ro.rail.server.importer.ImportBundle.TrainData;

/**
 * Importă gările și trenurile din fișier în baza de date.
 *
 * <ul>
 *   <li>Tot fișierul se validează ÎNAINTE de prima scriere ({@link DataValidator}).</li>
 *   <li>Scrierea se face într-o singură tranzacție: la orice eroare nu rămâne nimic pe jumătate.</li>
 *   <li>{@link ImportMode#INIT}: refuzat dacă baza conține deja gări sau trenuri, fără nicio modificare.</li>
 *   <li>{@link ImportMode#RESET}: șterge datele feroviare (gări, trenuri, circulații, întârzieri, conflicte)
 *       și reimportă; conturile utilizatorilor se păstrează. Dacă datele noi sunt invalide, cele vechi rămân.</li>
 *   <li>După import se generează circulațiile zilei curente, fără întârzieri, și se scriu
 *       {@code initialized_at} și {@code current_service_date} în {@code app_meta}.</li>
 * </ul>
 */
public final class ImportService {

    public static final String KEY_INITIALIZED_AT = "initialized_at";
    public static final String KEY_CURRENT_SERVICE_DATE = "current_service_date";

    private final Database database;
    private final StationDao stationDao;
    private final TrainDao trainDao;
    private final TrainRunDao runDao;
    private final AppMetaDao metaDao;
    private final DataValidator validator;
    private final Clock clock;

    public ImportService(Database database, StationDao stationDao, TrainDao trainDao,
                         TrainRunDao runDao, AppMetaDao metaDao, DataValidator validator, Clock clock) {
        this.database = Objects.requireNonNull(database, "database");
        this.stationDao = Objects.requireNonNull(stationDao, "stationDao");
        this.trainDao = Objects.requireNonNull(trainDao, "trainDao");
        this.runDao = Objects.requireNonNull(runDao, "runDao");
        this.metaDao = Objects.requireNonNull(metaDao, "metaDao");
        this.validator = Objects.requireNonNull(validator, "validator");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    /**
     * @throws ImportException date invalide sau {@code INIT} pe o bază populată; baza rămâne neschimbată
     */
    public ImportResult importBundle(ImportBundle bundle, ImportMode mode) {
        Objects.requireNonNull(mode, "mode");
        List<ValidationError> errors = validator.validate(bundle);
        if (!errors.isEmpty()) {
            throw new ImportException("Datele de import sunt invalide (" + errors.size() + " erori)", errors);
        }
        List<Station> stations = toStations(bundle);
        List<Train> trains = toTrains(bundle);
        LocalDate today = LocalDate.now(clock);

        return database.inTransaction(() -> {
            boolean populated = !stationDao.findAll().isEmpty() || !trainDao.findAll().isEmpty();
            if (mode == ImportMode.INIT && populated) {
                throw new ImportException(
                        "Baza de date conține deja date; nu s-a modificat nimic. Folosiți --reset pentru a o reinițializa.");
            }
            if (populated) {
                clearRailwayData();
            }
            for (Station s : stations) {
                stationDao.insert(s);
            }
            for (Train t : trains) {
                trainDao.insert(t);
            }
            for (Train t : trains) {
                runDao.insert(TrainRun.scheduled(t, today));
            }
            metaDao.put(KEY_INITIALIZED_AT, LocalDateTime.now(clock).truncatedTo(ChronoUnit.SECONDS).toString());
            metaDao.put(KEY_CURRENT_SERVICE_DATE, today.toString());
            return new ImportResult(stations.size(), trains.size(), trains.size());
        });
    }

    /** Ștergerea trenurilor șterge în cascadă traseele, circulațiile, întârzierile și conflictele; apoi gările. */
    private void clearRailwayData() {
        for (Train t : trainDao.findAll()) {
            trainDao.delete(t.id());
        }
        for (Station s : stationDao.findAll()) {
            stationDao.delete(s.id());
        }
    }

    private static List<Station> toStations(ImportBundle bundle) {
        List<Station> result = new ArrayList<>();
        for (StationData s : bundle.stations()) {
            result.add(new Station(s.id(), s.name(), s.platforms()));
        }
        return result;
    }

    private static List<Train> toTrains(ImportBundle bundle) {
        List<Train> result = new ArrayList<>();
        for (TrainData t : bundle.trains()) {
            List<RouteStop> stops = new ArrayList<>();
            int seq = 1;
            for (StopData s : t.stops()) {
                stops.add(new RouteStop(seq++, s.stationId(), time(s.arrival()), time(s.departure())));
            }
            result.add(new Train(t.id(), t.name(), stops));
        }
        return result;
    }

    private static DayTime time(String text) {
        if (text == null || text.isBlank()) {
            return null;
        }
        String[] parts = text.trim().split(":");
        return DayTime.of(Integer.parseInt(parts[0]), Integer.parseInt(parts[1]));
    }
}