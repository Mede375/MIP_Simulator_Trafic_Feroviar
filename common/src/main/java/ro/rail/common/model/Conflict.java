package ro.rail.common.model;

import java.time.LocalDate;

/**
 * Conflict într-o gară: trenul a dorit să sosească la {@code desiredTime}, dar toate liniile erau
 * ocupate, deci a primit {@code grantedTime}. Diferența este întârzierea suplimentară.
 */
public record Conflict(String stationId, String trainId, LocalDate date, int seq,
                       DayTime desiredTime, DayTime grantedTime) {

    public Conflict {
        if (stationId == null || stationId.isBlank()) {
            throw new IllegalArgumentException("Id-ul gării nu poate fi gol");
        }
        if (trainId == null || trainId.isBlank()) {
            throw new IllegalArgumentException("Id-ul trenului nu poate fi gol");
        }
        stationId = stationId.trim();
        trainId = trainId.trim();
        if (date == null) {
            throw new IllegalArgumentException("Data nu poate fi null");
        }
        if (seq < 1) {
            throw new IllegalArgumentException("seq trebuie să fie >= 1, primit: " + seq);
        }
        if (desiredTime == null || grantedTime == null) {
            throw new IllegalArgumentException("Ora dorită și ora acordată sunt obligatorii");
        }
        if (grantedTime.compareTo(desiredTime) <= 0) {
            throw new IllegalArgumentException("Ora acordată trebuie să fie după ora dorită");
        }
    }

    /** Întârzierea suplimentară, în minute. */
    public int extraDelayMinutes() {
        return grantedTime.getMinutes() - desiredTime.getMinutes();
    }
}