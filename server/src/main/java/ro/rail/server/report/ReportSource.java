package ro.rail.server.report;

/** De unde vin datele rapoartelor. Separat de calcul, ca să poată fi înlocuit în teste. */
@FunctionalInterface
public interface ReportSource {

    /**
     * Citește circulațiile și conflictele perioadei, terminând cu ziua curentă a simulării.
     * Zilele fără circulații nu apar în rezultat.
     *
     * @throws IllegalStateException               dacă baza nu are o zi curentă
     * @throws ro.rail.server.db.DatabaseException la eroare de citire
     */
    ReportInput load(ReportPeriod period);
}