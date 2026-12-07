package ro.rail.server.dao;

import java.util.List;
import java.util.Optional;
import ro.rail.common.model.DelayEvent;

/**
 * Acces la evenimentele de întârziere ({@code delay_event}).
 */
public interface DelayEventDao {

    Optional<DelayEvent> findById(long id);

    List<DelayEvent> findByRunId(long runId);

    /**
     * Inserează un eveniment de întârziere și întoarce id-ul generat.
     *
     * @param userId id-ul utilizatorului care a introdus întârzierea manuală, sau {@code null} pentru conflict
     * @param conflictId id-ul conflictului asociat, sau {@code null} pentru întârziere manuală
     */
    long insert(DelayEvent event, long runId, Long userId, Long conflictId, String createdAt);

    boolean delete(long id);
}