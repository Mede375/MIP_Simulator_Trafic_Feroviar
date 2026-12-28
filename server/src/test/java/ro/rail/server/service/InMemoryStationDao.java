package ro.rail.server.service;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.TreeMap;
import ro.rail.common.model.Station;
import ro.rail.server.dao.StationDao;
import ro.rail.server.db.DatabaseException;

/** {@link StationDao} în memorie, pentru teste fără bază de date; imită constrângerile UNIQUE din schemă. */
public final class InMemoryStationDao implements StationDao {

    private final TreeMap<String, Station> stations = new TreeMap<>();

    @Override
    public Optional<Station> findById(String id) {
        return Optional.ofNullable(stations.get(id));
    }

    @Override
    public List<Station> findAll() {
        return new ArrayList<>(stations.values());
    }

    @Override
    public void insert(Station station) {
        if (stations.containsKey(station.id()) || stations.values().stream().anyMatch(s -> s.name().equals(station.name()))) {
            throw new DatabaseException("UNIQUE constraint failed: station");
        }
        stations.put(station.id(), station);
    }

    @Override
    public boolean update(Station station) {
        if (!stations.containsKey(station.id())) {
            return false;
        }
        stations.put(station.id(), station);
        return true;
    }

    @Override
    public boolean delete(String id) {
        return stations.remove(id) != null;
    }
}