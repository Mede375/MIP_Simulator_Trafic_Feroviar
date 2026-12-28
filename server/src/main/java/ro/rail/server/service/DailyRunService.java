package ro.rail.server.service;

import java.time.LocalDate;
import java.util.HashSet;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import ro.rail.common.model.Train;
import ro.rail.common.model.TrainRun;
import ro.rail.server.dao.AppMetaDao;
import ro.rail.server.dao.TrainDao;
import ro.rail.server.dao.TrainRunDao;
import ro.rail.server.db.Database;
import ro.rail.server.importer.ImportService;

/**
 * Circulația zilnică. Orarul unui tren este același în fiecare zi; pentru fiecare zi există câte un
 * {@link TrainRun} per tren, cu orele efective egale cu cele planificate (întârzieri zero).
 *
 * <p>Comportament:
 * <ul>
 *   <li>{@link #generateRuns(LocalDate)} creează circulațiile care LIPSESC pentru o zi; cele existente
 *       (inclusiv cu întârzieri) nu se ating, deci apelul repetat nu duplică nimic.</li>
 *   <li>{@link #advanceDay()} trece la ziua următoare: generează circulațiile zilei {@code curentă + 1} și
 *       abia apoi mută {@code current_service_date}. Totul se face într-o singură tranzacție, deci la
 *       eroare data rămâne cea veche. Circulațiile zilelor trecute se păstrează pentru rapoarte.</li>
 *   <li>Data curentă a circulației se păstrează în {@code app_meta}, la cheia {@code current_service_date}.</li>
 * </ul>
 */
public final class DailyRunService {

    private final Database database;
    private final TrainDao trainDao;
    private final TrainRunDao runDao;
    private final AppMetaDao metaDao;

    public DailyRunService(Database database, TrainDao trainDao, TrainRunDao runDao, AppMetaDao metaDao) {
        this.database = Objects.requireNonNull(database, "database");
        this.trainDao = Objects.requireNonNull(trainDao, "trainDao");
        this.runDao = Objects.requireNonNull(runDao, "runDao");
        this.metaDao = Objects.requireNonNull(metaDao, "metaDao");
    }

    /** Data curentă a circulației, dacă baza a fost inițializată. */
    public Optional<LocalDate> currentDate() {
        return database.inTransaction(() ->
                metaDao.get(ImportService.KEY_CURRENT_SERVICE_DATE).map(LocalDate::parse));
    }

    /**
     * Creează circulațiile lipsă pentru {@code date}, câte una per tren, fără întârzieri.
     *
     * @return câte circulații noi s-au creat (0 dacă existau deja toate)
     */
    public int generateRuns(LocalDate date) {
        Objects.requireNonNull(date, "date");
        return database.inTransaction(() -> createMissingRuns(date));
    }

    /**
     * Trece la ziua următoare: generează circulațiile zilei {@code curentă + 1} și mută data curentă.
     *
     * @return noua dată curentă
     * @throws IllegalStateException dacă baza nu are încă o dată curentă (nu a fost inițializată)
     */
    public LocalDate advanceDay() {
        return database.inTransaction(() -> {
            LocalDate current = metaDao.get(ImportService.KEY_CURRENT_SERVICE_DATE)
                    .map(LocalDate::parse)
                    .orElseThrow(() -> new IllegalStateException(
                            "Baza de date nu are o zi curentă; importați datele mai întâi (--init)"));
            LocalDate next = current.plusDays(1);
            createMissingRuns(next);
            metaDao.put(ImportService.KEY_CURRENT_SERVICE_DATE, next.toString());
            return next;
        });
    }

    private int createMissingRuns(LocalDate date) {
        Set<String> trainsWithRun = new HashSet<>();
        for (TrainRun run : runDao.findByDate(date)) {
            trainsWithRun.add(run.train().id());
        }
        int created = 0;
        for (Train train : trainDao.findAll()) {
            if (!trainsWithRun.contains(train.id())) {
                runDao.insert(TrainRun.scheduled(train, date));
                created++;
            }
        }
        return created;
    }
}