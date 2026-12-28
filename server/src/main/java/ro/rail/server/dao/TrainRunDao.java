package ro.rail.server.dao;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import ro.rail.common.model.TrainRun;

/**
 * Acces la circulațiile zilnice ({@code train_run}) și opririle lor efective ({@code run_stop}).
 * Metodele se apelează în interiorul {@code Database.inTransaction(...)}.
 */
public interface TrainRunDao {

    Optional<TrainRun> findById(long runId);

    Optional<TrainRun> findByTrainAndDate(String trainId, LocalDate date);

    /** Id-ul circulației trenului în ziua dată (necesar pentru actualizări și pentru jurnalul de întârzieri). */
    Optional<Long> findRunId(String trainId, LocalDate date);

    List<TrainRun> findByDate(LocalDate date);

    /**
     * Inserează o circulație (împreună cu {@code run_stop}-urile ei) și întoarce id-ul generat.
     */
    long insert(TrainRun run);

    /** Actualizează starea efectivă a opririlor ({@code run_stop}) pentru circulația dată. */
    boolean updateStops(long runId, TrainRun run);

    boolean delete(long runId);
}