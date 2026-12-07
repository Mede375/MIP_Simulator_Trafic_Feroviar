package ro.rail.server.dao;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import ro.rail.common.model.Conflict;

/**
 * Acces la conflictele de capacitate din gări ({@code conflict}).
 */
public interface ConflictDao {

    Optional<Conflict> findById(long id);

    List<Conflict> findByDate(LocalDate date);

    List<Conflict> findByRunId(long runId);

    /** Inserează un conflict și întoarce id-ul generat. */
    long insert(Conflict conflict, long runId, int capacity, String detectedAt);

    boolean delete(long id);
}