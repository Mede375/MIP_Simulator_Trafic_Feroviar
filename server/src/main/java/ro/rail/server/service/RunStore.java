package ro.rail.server.service;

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
}