package ro.rail.server.report;

/** Raportul nu a putut fi scris pe disc; mesajul e pentru utilizator, cauza (de obicei IOException) e păstrată. */
public class ReportException extends RuntimeException {

    public ReportException(String message, Throwable cause) {
        super(message, cause);
    }
}