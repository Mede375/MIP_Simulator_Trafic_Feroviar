package ro.rail.server.report;

import java.time.LocalDate;
import java.util.Locale;

/**
 * Perioada unui raport, socotită până la ziua curentă a simulării (inclusiv ea):
 * <ul>
 *   <li>{@link #DAY} - doar ziua curentă;</li>
 *   <li>{@link #WEEK} - ultima săptămână, adică ultimele 7 zile, ziua curentă fiind ultima.</li>
 * </ul>
 */
public enum ReportPeriod {
    DAY(1),
    WEEK(7);

    private final int days;

    ReportPeriod(int days) {
        this.days = days;
    }

    /** Numărul de zile ale perioadei. */
    public int days() {
        return days;
    }

    /** Prima zi a perioadei, dată fiind ziua curentă a simulării. */
    public LocalDate firstDay(LocalDate currentDate) {
        return currentDate.minusDays(days - 1L);
    }

    /**
     * Citește perioada din text (DAY sau WEEK, indiferent de litere mari/mici).
     *
     * @throws IllegalArgumentException dacă textul lipsește sau nu este o perioadă cunoscută
     */
    public static ReportPeriod parse(String text) {
        if (text == null || text.isBlank()) {
            throw new IllegalArgumentException("Perioada raportului lipsește (DAY sau WEEK)");
        }
        try {
            return valueOf(text.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException(
                    "Perioadă necunoscută: \"" + text.trim() + "\" (se acceptă DAY sau WEEK)");
        }
    }
}