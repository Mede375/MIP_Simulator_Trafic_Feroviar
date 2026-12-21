package ro.rail.common.model;

/**
 * Oprirea unui tren într-o anumită zi: orele planificate (din {@link RouteStop}) și cele efective.
 * Corespunde unei {@link RouteStop} prin {@code seq}. Obiectul este imuabil.
 */
public record RunStop(int seq, String stationId,
                      DayTime plannedArrival, DayTime plannedDeparture,
                      DayTime actualArrival, DayTime actualDeparture) {

    public RunStop {
        if (seq < 1) {
            throw new IllegalArgumentException("seq trebuie să fie >= 1, primit: " + seq);
        }
        if (stationId == null || stationId.isBlank()) {
            throw new IllegalArgumentException("Id-ul gării nu poate fi gol");
        }
        stationId = stationId.trim();
        if ((plannedArrival == null) != (actualArrival == null)) {
            throw new IllegalArgumentException("Sosirea planificată și cea efectivă trebuie să existe împreună");
        }
        if ((plannedDeparture == null) != (actualDeparture == null)) {
            throw new IllegalArgumentException("Plecarea planificată și cea efectivă trebuie să existe împreună");
        }
        if (plannedArrival == null && plannedDeparture == null) {
            throw new IllegalArgumentException("O oprire trebuie să aibă măcar sosire sau plecare");
        }
    }

    /** Oprire fără întârziere, pornind de la oprirea din traseu. */
    public static RunStop scheduled(RouteStop routeStop) {
        return new RunStop(routeStop.seq(), routeStop.stationId(),
                routeStop.arrival(), routeStop.departure(),
                routeStop.arrival(), routeStop.departure());
    }

    /** Adevărat dacă această oprire corespunde opririi din traseu (același seq și aceeași gară). */
    public boolean matches(RouteStop routeStop) {
        return seq == routeStop.seq() && stationId.equals(routeStop.stationId());
    }

    /**
     * Întârzierea în minute față de plan (0 dacă la timp). Se măsoară la sosire,
     * iar la prima oprire, care nu are sosire, la plecare.
     */
    public int delayMinutes() {
        if (plannedArrival != null) {
            return actualArrival.getMinutes() - plannedArrival.getMinutes();
        }
        return actualDeparture.getMinutes() - plannedDeparture.getMinutes();
    }

    /**
     * Oprire nouă, cu orele efective egale cu cele planificate plus {@code delayMinutes}.
     *
     * @throws DayOverflowException dacă vreo oră iese din ziua de circulație
     */
    public RunStop withDelay(int delayMinutes) {
        DayTime newArrival = plannedArrival == null ? null : plannedArrival.plus(delayMinutes);
        DayTime newDeparture = plannedDeparture == null ? null : plannedDeparture.plus(delayMinutes);
        return new RunStop(seq, stationId, plannedArrival, plannedDeparture, newArrival, newDeparture);
    }
}