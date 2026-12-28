package ro.rail.server.service;

import java.util.List;
import java.util.Objects;
import java.util.Optional;
import ro.rail.common.model.Station;
import ro.rail.common.model.Train;
import ro.rail.server.auth.AuthService;
import ro.rail.server.command.CommandException;
import ro.rail.server.dao.StationDao;
import ro.rail.server.dao.TrainDao;
import ro.rail.server.db.Database;

/**
 * Administrarea rețelei: gări (și, la T26, trenuri și trasee). Fiecare operație rulează într-o singură
 * tranzacție, deci verificarea („există deja?”, „e folosită?”) și scrierea sunt atomice.
 *
 * <p>Erorile de utilizator se semnalează prin {@link CommandException}: {@code NOT_FOUND} pentru o gară
 * inexistentă, {@code VALIDATION} pentru date greșite (gară duplicată, nume luat, gară folosită într-un
 * traseu). Valorile invalide ale modelului ({@code platforms < 1}, id sau nume gol) aruncă
 * {@link IllegalArgumentException}, pe care dispecerul o transformă tot în {@code VALIDATION}.
 */
public final class NetworkService {

    private final AuthService.Transactor transactor;
    private final StationDao stations;
    private final TrainDao trains;

    public NetworkService(Database database, StationDao stations, TrainDao trains) {
        this(Objects.requireNonNull(database, "database")::inTransaction, stations, trains);
    }

    public NetworkService(AuthService.Transactor transactor, StationDao stations, TrainDao trains) {
        this.transactor = Objects.requireNonNull(transactor, "transactor");
        this.stations = Objects.requireNonNull(stations, "stations");
        this.trains = Objects.requireNonNull(trains, "trains");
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
     *                                  numele e luat de altă gară
     * @throws IllegalArgumentException dacă numele e gol sau {@code platforms < 1}
     */
    public Station updateStation(String id, String name, Integer platforms) {
        if (name == null && platforms == null) {
            throw CommandException.validation("Nu s-a cerut nicio modificare: dați numele și/sau numărul de linii");
        }
        return transactor.inTransaction(() -> {
            Station current = requireStation(id);
            Station updated = new Station(current.id(),
                    name == null ? current.name() : name,
                    platforms == null ? current.platforms() : platforms);
            requireNameFree(updated.name(), updated.id());
            stations.update(updated);
            return updated;
        });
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