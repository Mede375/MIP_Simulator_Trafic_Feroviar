package ro.rail.server.service;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;
import ro.rail.common.model.RouteStop;
import ro.rail.common.model.RunStop;
import ro.rail.common.model.Station;
import ro.rail.common.model.Train;
import ro.rail.common.model.TrainRun;
import ro.rail.common.protocol.ErrorCode;
import ro.rail.server.auth.AuthService;
import ro.rail.server.command.CommandException;
import ro.rail.server.dao.StationDao;
import ro.rail.server.dao.TrainDao;
import ro.rail.server.dao.TrainRunDao;
import ro.rail.server.db.Database;

/**
 * Administrarea rețelei: gări, trenuri și trasee. Fiecare operație rulează într-o singură
 * tranzacție, deci verificarea („există deja?”, „e folosită?”) și scrierea sunt atomice.
 *
 * <p>Erorile de utilizator se semnalează prin {@link CommandException}: {@code NOT_FOUND} pentru o gară
 * inexistentă, {@code VALIDATION} pentru date greșite (gară duplicată, nume luat, gară folosită într-un
 * traseu). Valorile invalide ale modelului ({@code platforms < 1}, id sau nume gol) aruncă
 * {@link IllegalArgumentException}, pe care dispecerul o transformă tot în {@code VALIDATION}.
 *
 * <p>Trenurile: traseul se validează (ordine, ore, gări existente, fără gară repetată). Când serviciul are
 * acces la circulațiile zilnice, o schimbare de traseu reface circulația zilei curente din noul orar
 * (schimbarea e permisă doar dacă trenul nu are întârzieri, fiindcă orarul pe care s-ar fi acumulat nu mai
 * există), iar un tren nou primește
 * circulația zilei. Ștergerea unui tren șterge, prin CASCADE, și circulațiile lui.
 *
 * <p>Protecția simulării: un tren cu întârzieri active în ziua curentă nu își poate schimba traseul și nu poate
 * fi șters, iar o gară cu întârzieri active nu își poate schimba numărul de linii; toate întorc
 * {@code SIMULATION_ACTIVE} și nu schimbă nimic. Redenumirea unui tren sau a unei gări e permisă oricând.
 *
 * <p>După commit se apelează {@code afterChange}, prin care simularea își reîncarcă ziua din baza de date și
 * rulează din nou verificarea conflictelor (vezi {@link SimulationService#refreshAfterChange()}).
 */
public final class NetworkService {

    private final AuthService.Transactor transactor;
    private final StationDao stations;
    private final TrainDao trains;
    private final TrainRunDao runs;                          // null = fără circulații zilnice
    private final Supplier<Optional<LocalDate>> currentDate; // data curentă a circulației
    private final Runnable afterChange;                      // apelat după commit, la schimbări de trenuri

    public NetworkService(Database database, StationDao stations, TrainDao trains) {
        this(Objects.requireNonNull(database, "database")::inTransaction, stations, trains);
    }

    public NetworkService(AuthService.Transactor transactor, StationDao stations, TrainDao trains) {
        this(transactor, stations, trains, null, Optional::empty, () -> { });
    }

    /** Varianta de producție: circulațiile zilei se țin la zi, iar simularea se reîncarcă după fiecare schimbare. */
    public NetworkService(Database database, StationDao stations, TrainDao trains, TrainRunDao runs,
                          DailyRunService dailyRuns, Runnable afterChange) {
        this(Objects.requireNonNull(database, "database")::inTransaction, stations, trains, runs,
                Objects.requireNonNull(dailyRuns, "dailyRuns")::currentDate, afterChange);
    }

    public NetworkService(AuthService.Transactor transactor, StationDao stations, TrainDao trains,
                          TrainRunDao runs, Supplier<Optional<LocalDate>> currentDate, Runnable afterChange) {
        this.transactor = Objects.requireNonNull(transactor, "transactor");
        this.stations = Objects.requireNonNull(stations, "stations");
        this.trains = Objects.requireNonNull(trains, "trains");
        this.runs = runs;
        this.currentDate = Objects.requireNonNull(currentDate, "currentDate");
        this.afterChange = Objects.requireNonNull(afterChange, "afterChange");
    }

    /** Toate gările, ordonate după id. */
    public List<Station> listStations() {
        return transactor.inTransaction(stations::findAll);
    }

    /** @throws CommandException NOT_FOUND dacă gara nu există */
    public Station getStation(String id) {
        return transactor.inTransaction(() -> requireStation(id));
    }

    /**
     * Creează o gară.
     *
     * @throws IllegalArgumentException dacă id-ul sau numele e gol sau {@code platforms < 1}
     * @throws CommandException         VALIDATION dacă id-ul sau numele (fără a ține cont de majuscule) există deja
     */
    public Station createStation(String id, String name, int platforms) {
        Station station = new Station(id, name, platforms);
        return transactor.inTransaction(() -> {
            if (stations.findById(station.id()).isPresent()) {
                throw CommandException.validation("Gara cu id-ul " + station.id() + " există deja");
            }
            requireNameFree(station.name(), station.id());
            stations.insert(station);
            return station;
        });
    }

    /**
     * Modifică numele și/sau numărul de linii al unei gări; id-ul nu se schimbă. Câmpurile {@code null}
     * rămân neschimbate.
     *
     * @throws CommandException         NOT_FOUND dacă gara nu există; VALIDATION dacă nu se modifică nimic sau
     *                                  numele e luat de altă gară; SIMULATION_ACTIVE dacă se schimbă numărul de
     *                                  linii cât timp un tren are întârzieri active în gară
     * @throws IllegalArgumentException dacă numele e gol sau {@code platforms < 1}
     */
    public Station updateStation(String id, String name, Integer platforms) {
        if (name == null && platforms == null) {
            throw CommandException.validation("Nu s-a cerut nicio modificare: dați numele și/sau numărul de linii");
        }
        boolean[] capacityChanged = new boolean[1];
        Station updated = transactor.inTransaction(() -> {
            Station current = requireStation(id);
            Station next = new Station(current.id(),
                    name == null ? current.name() : name,
                    platforms == null ? current.platforms() : platforms);
            requireNameFree(next.name(), next.id());
            capacityChanged[0] = next.platforms() != current.platforms();
            if (capacityChanged[0]) {
                requireNoActiveDelaysAt(current);
            }
            stations.update(next);
            return next;
        });
        if (capacityChanged[0]) {
            afterChange.run(); // noua capacitate poate crea sau desface conflicte
        }
        return updated;
    }

    /**
     * Șterge o gară care nu face parte din niciun traseu.
     *
     * @throws CommandException NOT_FOUND dacă gara nu există; VALIDATION dacă e folosită într-un traseu
     */
    public void deleteStation(String id) {
        transactor.inTransaction(() -> {
            Station station = requireStation(id);
            List<String> users = trains.findAll().stream()
                    .filter(t -> t.stops().stream().anyMatch(s -> s.stationId().equals(station.id())))
                    .map(Train::id)
                    .toList();
            if (!users.isEmpty()) {
                throw CommandException.validation("Gara " + station.id() + " nu poate fi ștearsă: face parte din "
                        + "traseul trenurilor " + String.join(", ", users));
            }
            stations.delete(station.id());
            return null;
        });
    }

    // ---- trenuri și trasee ----------------------------------------------------------------------

    /** Toate trenurile cu traseele lor, ordonate după id. */
    public List<Train> listTrains() {
        return transactor.inTransaction(trains::findAll);
    }

    /** @throws CommandException NOT_FOUND dacă trenul nu există */
    public Train getTrain(String id) {
        return transactor.inTransaction(() -> requireTrain(id));
    }

    /**
     * Creează un tren cu traseul lui; opririle primesc seq 1..n în ordinea dată. Trenul primește imediat
     * circulația zilei curente.
     *
     * @throws IllegalArgumentException dacă traseul nu e valid (sub 2 opriri, ore lipsă sau care merg înapoi)
     * @throws CommandException         VALIDATION dacă trenul există, o gară nu există sau se repetă
     */
    public Train createTrain(String id, String name, List<RouteStop> route) {
        Train train = new Train(id, name, route);
        Train created = transactor.inTransaction(() -> {
            if (trains.findById(train.id()).isPresent()) {
                throw CommandException.validation("Trenul " + train.id() + " există deja");
            }
            requireRouteStations(train);
            trains.insert(train);
            currentRunDate().ifPresent(date -> runs.insert(TrainRun.scheduled(train, date)));
            return train;
        });
        afterChange.run();
        return created;
    }

    /**
     * Modifică numele și/sau traseul unui tren; câmpurile {@code null} rămân neschimbate. Dacă traseul se
     * schimbă (permis doar fără întârzieri active), circulația zilei curente se recreează din noul orar.
     *
     * @throws CommandException         NOT_FOUND dacă trenul nu există; VALIDATION dacă nu se cere nicio schimbare
     *                                  sau traseul are gări inexistente / repetate; SIMULATION_ACTIVE dacă se
     *                                  schimbă traseul unui tren care are întârzieri active în ziua curentă
     *                                  (redenumirea e permisă oricând)
     * @throws IllegalArgumentException dacă traseul nu e valid sau numele e doar spații
     */
    public Train updateTrain(String id, String name, List<RouteStop> route) {
        if (name == null && route == null) {
            throw CommandException.validation("Nu s-a cerut nicio modificare: dați numele și/sau traseul");
        }
        Train updated = transactor.inTransaction(() -> {
            Train current = requireTrain(id);
            Train next = new Train(current.id(), name == null ? current.name() : name,
                    route == null ? current.stops() : route);
            requireRouteStations(next);
            if (!next.stops().equals(current.stops())) {
                requireNoActiveDelays(current); // înainte de orice scriere
            }
            trains.update(next);
            if (!next.stops().equals(current.stops())) {
                resetCurrentRun(next);
            }
            return next;
        });
        afterChange.run();
        return updated;
    }

    /**
     * Șterge un tren împreună cu traseul și circulațiile lui (inclusiv istoricul de întârzieri și conflicte).
     *
     * @throws CommandException NOT_FOUND dacă trenul nu există; SIMULATION_ACTIVE dacă trenul are întârzieri
     *                          active în ziua curentă
     */
    public void deleteTrain(String id) {
        transactor.inTransaction(() -> {
            Train train = requireTrain(id);
            requireNoActiveDelays(train);
            trains.delete(train.id());
            return null;
        });
        afterChange.run();
    }

    /**
     * Un tren are întârzieri active dacă circulația lui din ziua curentă are cel puțin o oprire cu întârziere
     * (manuală sau venită dintr-un conflict). Citirea e în aceeași tranzacție cu modificarea, deci o
     * întârziere introdusă între verificare și scriere nu se poate pierde.
     */
    private void requireNoActiveDelays(Train train) {
        currentRunDate().flatMap(date -> runs.findByTrainAndDate(train.id(), date)).ifPresent(run -> {
            int max = run.stops().stream().mapToInt(RunStop::delayMinutes).max().orElse(0);
            if (max > 0) {
                throw new CommandException(ErrorCode.SIMULATION_ACTIVE, "Trenul " + train.id()
                        + " are întârzieri active în ziua curentă (până la " + max + " min); traseul nu poate fi "
                        + "modificat și trenul nu poate fi șters cât timp simularea este activă");
            }
        });
    }

    /** O gară are întârzieri active dacă un tren din ziua curentă are întârziere la oprirea din ea. */
    private void requireNoActiveDelaysAt(Station station) {
        currentRunDate().ifPresent(date -> {
            List<String> delayed = runs.findByDate(date).stream()
                    .filter(run -> run.stops().stream()
                            .anyMatch(s -> s.stationId().equals(station.id()) && s.delayMinutes() > 0))
                    .map(run -> run.train().id())
                    .toList();
            if (!delayed.isEmpty()) {
                throw new CommandException(ErrorCode.SIMULATION_ACTIVE, "Gara " + station.id()
                        + " are întârzieri active în ziua curentă (trenurile " + String.join(", ", delayed)
                        + "); numărul de linii nu poate fi schimbat cât timp simularea este activă");
            }
        });
    }

    private void resetCurrentRun(Train train) {
        currentRunDate().ifPresent(date -> {
            runs.findRunId(train.id(), date).ifPresent(runs::delete);
            runs.insert(TrainRun.scheduled(train, date));
        });
    }

    private Optional<LocalDate> currentRunDate() {
        return runs == null ? Optional.empty() : currentDate.get();
    }

    private void requireRouteStations(Train train) {
        Set<String> seen = new HashSet<>();
        List<String> missing = new ArrayList<>();
        for (RouteStop stop : train.stops()) {
            if (!seen.add(stop.stationId())) {
                throw CommandException.validation("Gara " + stop.stationId() + " apare de mai multe ori în traseul "
                        + "trenului " + train.id());
            }
            if (stations.findById(stop.stationId()).isEmpty()) {
                missing.add(stop.stationId());
            }
        }
        if (!missing.isEmpty()) {
            throw CommandException.validation("Traseul trenului " + train.id() + " conține gări inexistente: "
                    + String.join(", ", missing));
        }
    }

    private Train requireTrain(String id) {
        if (id == null || id.isBlank()) {
            throw CommandException.validation("Id-ul trenului este obligatoriu");
        }
        return trains.findById(id.trim())
                .orElseThrow(() -> CommandException.notFound("Trenul " + id.trim() + " nu există"));
    }

    private Station requireStation(String id) {
        if (id == null || id.isBlank()) {
            throw CommandException.validation("Id-ul gării este obligatoriu");
        }
        return stations.findById(id.trim())
                .orElseThrow(() -> CommandException.notFound("Gara " + id.trim() + " nu există"));
    }

    private void requireNameFree(String name, String ownId) {
        Optional<Station> clash = stations.findAll().stream()
                .filter(s -> !s.id().equals(ownId) && s.name().equalsIgnoreCase(name))
                .findFirst();
        if (clash.isPresent()) {
            throw CommandException.validation("Numele \"" + name + "\" este deja folosit de gara " + clash.get().id());
        }
    }
}