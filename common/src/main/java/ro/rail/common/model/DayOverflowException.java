package ro.rail.common.model;

/**
 * Aruncată când o operație cu timp ar depăși ziua de circulație (00:00–23:59).
 */
public class DayOverflowException extends RuntimeException {

    public DayOverflowException(String message) {
        super(message);
    }
}