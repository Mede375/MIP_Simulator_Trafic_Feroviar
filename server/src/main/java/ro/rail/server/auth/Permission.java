package ro.rail.server.auth;

/** Permisiuni atomice verificate de server la fiecare operație protejată. Nu se persistă. */
public enum Permission {
    /** Consultarea gărilor, trenurilor, orarelor, conflictelor și a ocupării. */
    VIEW_NETWORK,
    /** Introducerea unei întârzieri. */
    ENTER_DELAY,
    /** Modificarea datelor de bază (gări, trenuri, trasee) și trecerea la ziua următoare. */
    EDIT_NETWORK,
    /** Administrarea utilizatorilor. */
    MANAGE_USERS,
    /** Generarea rapoartelor. */
    GENERATE_REPORTS
}