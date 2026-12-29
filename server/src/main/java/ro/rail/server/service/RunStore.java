package ro.rail.server.service;

import java.util.List;
import java.util.Map;
import ro.rail.common.model.Conflict;
import ro.rail.common.model.DelayEvent;
import ro.rail.common.model.TrainRun;

/**
 * Sursa persistentă a circulației zilnice, așa cum o vede {@link SimulationService}. Fiecare metodă este
 * atomică: ori reușește întreagă, ori nu schimbă nimic în baza de date.
 */
public interface RunStore {

    /**
     * Încarcă ziua curentă: se asigură că fiecare tren are circulația zilei și le citește pe toate.
     *
     * @throws IllegalStateException dacă baza nu are o zi curentă (nu a fost inițializată)
     */
    DaySnapshot loadCurrentDay();

    /**
     * Trece la ziua următoare (generează circulațiile ei și mută data curentă) și o încarcă, totul atomic.
     *
     * @throws IllegalStateException dacă baza nu are o zi curentă
     */
    DaySnapshot advanceDay();

    /**
     * Scrie, într-o singură tranzacție, opririle efective ale circulației ({@code run_stop}) și jurnalul
     * întârzierii ({@code delay_event}). La orice eroare nu rămâne nimic scris.
     *
     * @param updated circulația cu întârzierea deja propagată
     * @param event   întârzierea introdusă
     * @param userId  utilizatorul care a introdus-o
     * @throws ro.rail.server.db.DatabaseException la eroare SQL (după rollback)
     */
    default void applyDelay(TrainRun updated, DelayEvent event, long userId) {
        throw new UnsupportedOperationException("Această sursă nu poate scrie întârzieri");
    }

    /** Liniile fiecărei gări (id gară → număr de linii), citite din baza de date. */
    default Map<String, Integer> stationCapacities() {
        throw new UnsupportedOperationException("Această sursă nu cunoaște capacitatea gărilor");
    }

    /**
     * Scrie, într-o singură tranzacție, o întârziere manuală împreună cu efectele conflictelor: opririle
     * efective ale tuturor circulațiilor modificate ({@code run_stop}), întârzierea manuală, conflictele
     * ({@code conflict}) și întârzierile din conflicte ({@code delay_event} de tip CONFLICT, legate de
     * conflict). La orice eroare nu rămâne nimic scris.
     *
     * @throws ro.rail.server.db.DatabaseException la eroare SQL (după rollback)
     */
    default void applyChange(DelayChange change) {
        throw new UnsupportedOperationException("Această sursă nu poate scrie conflicte");
    }

    /**
     * Scrie, într-o singură tranzacție, rezultatul unei verificări de conflicte făcute fără o întârziere
     * manuală (de pildă după ce s-a schimbat rețeaua): opririle efective ale circulațiilor modificate,
     * conflictele ({@code conflict}) și întârzierile din conflicte ({@code delay_event} de tip CONFLICT, fără
     * utilizator). La orice eroare nu rămâne nimic scris.
     *
     * @throws ro.rail.server.db.DatabaseException la eroare SQL (după rollback)
     */
    default void applyConflicts(List<TrainRun> changedRuns, List<Conflict> conflicts,
                                Map<String, Integer> capacities) {
        throw new UnsupportedOperationException("Această sursă nu poate scrie conflicte");
    }
}