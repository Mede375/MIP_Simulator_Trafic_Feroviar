package ro.rail.server.service;

import java.time.LocalDate;
import java.util.List;
import ro.rail.common.model.Conflict;

/** Sursa conflictelor deja rezolvate (persistate) ale unei zile, pentru consultare. */
@FunctionalInterface
public interface ConflictSource {

    /**
     * @return conflictele zilei, în ordinea detectării (listă nemodificabilă; goală dacă nu există)
     * @throws ro.rail.server.db.DatabaseException la eroare de citire
     */
    List<Conflict> conflictsOn(LocalDate date);
}