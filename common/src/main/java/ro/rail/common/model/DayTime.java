package ro.rail.common.model;

/**
 * Moment în ziua de circulație, reținut ca număr de minute de la miezul nopții (0–1439).
 * Clasa este imuabilă: orice operație întoarce o instanță nouă.
 */
public final class DayTime implements Comparable<DayTime> {

    public static final int MINUTES_PER_DAY = 24 * 60;
    public static final int MAX_MINUTES = MINUTES_PER_DAY - 1;

    private final int minutes;

    private DayTime(int minutes) {
        if (minutes < 0 || minutes > MAX_MINUTES) {
            throw new IllegalArgumentException(
                    "Minutele trebuie să fie între 0 și " + MAX_MINUTES + ", primit: " + minutes);
        }
        this.minutes = minutes;
    }

    public static DayTime ofMinutes(int minutes) {
        return new DayTime(minutes);
    }

    public static DayTime of(int hour, int minute) {
        if (hour < 0 || hour > 23) {
            throw new IllegalArgumentException("Ora trebuie să fie între 0 și 23, primit: " + hour);
        }
        if (minute < 0 || minute > 59) {
            throw new IllegalArgumentException("Minutul trebuie să fie între 0 și 59, primit: " + minute);
        }
        return new DayTime(hour * 60 + minute);
    }

    public int getMinutes() {
        return minutes;
    }

    public int getHour() {
        return minutes / 60;
    }

    public int getMinute() {
        return minutes % 60;
    }

    /**
     * Adaugă (sau scade, dacă valoarea e negativă) minute.
     *
     * @throws DayOverflowException dacă rezultatul iese din intervalul 00:00–23:59
     */
    public DayTime plus(int minutesToAdd) {
        long result = (long) minutes + minutesToAdd;
        if (result < 0 || result > MAX_MINUTES) {
            throw new DayOverflowException(
                    "Depășirea zilei: " + format() + " + " + minutesToAdd + " minute");
        }
        return new DayTime((int) result);
    }

    /** Formatul HH:MM, de exemplu 09:05. */
    public String format() {
        return String.format("%02d:%02d", getHour(), getMinute());
    }

    @Override
    public int compareTo(DayTime other) {
        return Integer.compare(minutes, other.minutes);
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof DayTime other)) {
            return false;
        }
        return minutes == other.minutes;
    }

    @Override
    public int hashCode() {
        return Integer.hashCode(minutes);
    }

    @Override
    public String toString() {
        return format();
    }
}