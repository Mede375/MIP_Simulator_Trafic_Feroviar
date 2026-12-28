package ro.rail.common.protocol;

/** Coduri de eroare stabile, trimise în {@code Response.code}. */
public enum ErrorCode {
    /** JSON invalid, câmp lipsă sau operație necunoscută. */
    BAD_REQUEST,
    /** Lipsește tokenul sau sesiunea nu mai e validă. */
    AUTH_REQUIRED,
    /** Utilizatorul autentificat nu are permisiunea cerută. */
    FORBIDDEN,
    /** Obiectul cerut nu există. */
    NOT_FOUND,
    /** Datele cererii nu respectă regulile (câmp invalid, duplicat etc.). */
    VALIDATION,
    /** Sosirea sau plecarea ar depăși ziua de circulație (23:59). */
    DAY_OVERFLOW,
    /** Operația nu e permisă cât timp o simulare este activă. */
    SIMULATION_ACTIVE,
    /** Eroare la accesul în baza de date; nu a rămas nicio modificare parțială. */
    DB_ERROR,
    /** Eroare neașteptată pe server. */
    INTERNAL_ERROR
}