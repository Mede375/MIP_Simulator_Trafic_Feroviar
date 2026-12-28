package ro.rail.server.service;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import ro.rail.common.model.TrainRun;
import ro.rail.server.dao.TrainRunDao;
import ro.rail.server.db.DatabaseException;

/** {@link TrainRunDao} în memorie, pentru teste fără bază de date; respectă unicitatea (tren, zi). */
public final class InMemoryTrainRunDao implements TrainRunDao {

    private final Map<Long, TrainRun> runs = new TreeMap<>();
    private long nextId = 1;

    @Override
    public Optional<TrainRun> findById(long runId) {
        return Optional.ofNullable(runs.get(runId));
    }

    @Override
    public Optional<TrainRun> findByTrainAndDate(String trainId, LocalDate date) {
        return findRunId(trainId, date).map(runs::get);
    }

    @Override
    public Optional<Long> findRunId(String trainId, LocalDate date) {
        return runs.entrySet().stream()
                .filter(e -> e.getValue().train().id().equals(trainId) && e.getValue().date().equals(date))
                .map(Map.Entry::getKey)
                .findFirst();
    }

    @Override
    public List<TrainRun> findByDate(LocalDate date) {
        List<TrainRun> result = new ArrayList<>();
        for (TrainRun run : runs.values()) {
            if (run.date().equals(date)) {
                result.add(run);
            }
        }
        result.sort(Comparator.comparing(r -> r.train().id()));
        return result;
    }

    @Override
    public long insert(TrainRun run) {
        if (findRunId(run.train().id(), run.date()).isPresent()) {
            throw new DatabaseException("UNIQUE constraint failed: train_run");
        }
        long id = nextId++;
        runs.put(id, run);
        return id;
    }

    @Override
    public boolean updateStops(long runId, TrainRun run) {
        if (!runs.containsKey(runId)) {
            return false;
        }
        runs.put(runId, run);
        return true;
    }

    @Override
    public boolean delete(long runId) {
        return runs.remove(runId) != null;
    }
}