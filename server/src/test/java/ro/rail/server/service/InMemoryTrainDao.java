package ro.rail.server.service;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.TreeMap;
import ro.rail.common.model.Train;
import ro.rail.server.dao.TrainDao;
import ro.rail.server.db.DatabaseException;

/** {@link TrainDao} în memorie, pentru teste fără bază de date. */
public final class InMemoryTrainDao implements TrainDao {

    private final TreeMap<String, Train> trains = new TreeMap<>();

    @Override
    public Optional<Train> findById(String id) {
        return Optional.ofNullable(trains.get(id));
    }

    @Override
    public List<Train> findAll() {
        return new ArrayList<>(trains.values());
    }

    @Override
    public void insert(Train train) {
        if (trains.containsKey(train.id())) {
            throw new DatabaseException("UNIQUE constraint failed: train.id");
        }
        trains.put(train.id(), train);
    }

    @Override
    public boolean update(Train train) {
        if (!trains.containsKey(train.id())) {
            return false;
        }
        trains.put(train.id(), train);
        return true;
    }

    @Override
    public boolean delete(String id) {
        return trains.remove(id) != null;
    }
}