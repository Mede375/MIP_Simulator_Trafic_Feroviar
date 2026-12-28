package ro.rail.server.service;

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
}