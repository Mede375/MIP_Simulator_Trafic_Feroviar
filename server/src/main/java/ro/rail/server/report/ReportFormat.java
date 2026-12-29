package ro.rail.server.report;

import java.util.Locale;

/** Formatul de ieșire al unui raport și extensia fișierului. */
public enum ReportFormat {
    MARKDOWN("md"),
    PDF("pdf");

    private final String extension;

    ReportFormat(String extension) {
        this.extension = extension;
    }

    /** Extensia fișierului, fără punct. */
    public String extension() {
        return extension;
    }

    /**
     * Citește formatul din text: MARKDOWN (sau MD) ori PDF, indiferent de litere mari/mici.
     *
     * @throws IllegalArgumentException dacă textul lipsește sau nu este un format cunoscut
     */
    public static ReportFormat parse(String text) {
        if (text == null || text.isBlank()) {
            throw new IllegalArgumentException("Formatul raportului lipsește (MARKDOWN sau PDF)");
        }
        String normalized = text.trim().toUpperCase(Locale.ROOT);
        if (normalized.equals("MD")) {
            return MARKDOWN;
        }
        try {
            return valueOf(normalized);
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException(
                    "Format necunoscut: \"" + text.trim() + "\" (se acceptă MARKDOWN sau PDF)");
        }
    }
}