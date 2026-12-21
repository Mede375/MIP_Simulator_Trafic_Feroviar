package ro.rail.server.importer;

import java.util.List;

/**
 * Importul nu s-a făcut: fișier ilizibil, date invalide sau mod de import refuzat.
 * În toate cazurile baza de date a rămas neschimbată.
 */
public class ImportException extends RuntimeException {

    private final List<ValidationError> errors;

    public ImportException(String message) {
        this(message, List.of());
    }

    public ImportException(String message, List<ValidationError> errors) {
        super(message);
        this.errors = List.copyOf(errors);
    }

    /** Erorile de validare (goală dacă motivul nu ține de conținutul fișierului). */
    public List<ValidationError> errors() {
        return errors;
    }
}