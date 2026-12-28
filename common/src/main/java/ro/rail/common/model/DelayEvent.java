package ro.rail.common.model;

import java.time.LocalDate;

/**
 * O întârziere înregistrată: la oprirea {@code seq} a trenului, în ziua {@code date}.
 * {@code minutes} este întârzierea în minute (strict pozitivă).
 */
public record DelayEvent(String trainId, LocalDate date, int seq, String stationId,
                         int minutes, DelayType type) {

    public DelayEvent {
        if (trainId == null || trainId.isBlank()) {
            throw new IllegalArgumentException("Id-ul trenului nu poate fi gol");
        }
        if (date == null) {
            throw new IllegalArgumentException("Data nu poate fi null");
        }
        if (seq < 1) {
            throw new IllegalArgumentException("seq trebuie să fie >= 1, primit: " + seq);
        }
        if (stationId == null || stationId.isBlank()) {
            throw new IllegalArgumentException("Id-ul gării nu poate fi gol");
        }
        trainId = trainId.trim();
        stationId = stationId.trim();
        if (minutes <= 0) {
            throw new IllegalArgumentException("Întârzierea trebuie să fie pozitivă, primit: " + minutes);
        }
        if (type == null) {
            throw new IllegalArgumentException("Tipul întârzierii nu poate fi null");
        }
    }
}