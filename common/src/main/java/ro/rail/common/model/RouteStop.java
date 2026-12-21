package ro.rail.common.model;

/**
 * O oprire din traseul unui tren. {@code seq} începe de la 1.
 * Prima oprire are doar plecare (arrival == null), ultima doar sosire (departure == null),
 * iar cele intermediare le au pe amândouă. Regula pe poziție este verificată în {@link Train},
 * singurul loc care cunoaște tot traseul.
 */
public record RouteStop(int seq, String stationId, DayTime arrival, DayTime departure) {

    public RouteStop {
        if (seq < 1) {
            throw new IllegalArgumentException("seq trebuie să fie >= 1, primit: " + seq);
        }
        if (stationId == null || stationId.isBlank()) {
            throw new IllegalArgumentException("Id-ul gării nu poate fi gol");
        }
        stationId = stationId.trim();
        if (arrival == null && departure == null) {
            throw new IllegalArgumentException("O oprire trebuie să aibă măcar sosire sau plecare");
        }
        if (arrival != null && departure != null && arrival.compareTo(departure) > 0) {
            throw new IllegalArgumentException(
                    "Sosirea (" + arrival + ") nu poate fi după plecare (" + departure + ")");
        }
    }

    public boolean hasArrival() {
        return arrival != null;
    }

    public boolean hasDeparture() {
        return departure != null;
    }

    /** Durata staționării planificate în minute (0 dacă lipsesc sosirea sau plecarea). */
    public int plannedDwell() {
        if (arrival == null || departure == null) {
            return 0;
        }
        return departure.getMinutes() - arrival.getMinutes();
    }
}