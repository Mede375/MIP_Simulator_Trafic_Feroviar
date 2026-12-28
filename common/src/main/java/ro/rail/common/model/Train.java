package ro.rail.common.model;

import java.util.List;
import java.util.Optional;
/**
 * Tren cu traseul lui planificat. Numele este opțional (de exemplu categoria trenului). Traseul este validat la construire:
 * seq 1..n fără goluri, prima oprire fără sosire, ultima fără plecare,
 * cele intermediare cu ambele, iar orele nu merg înapoi.
 */
public record Train(String id, String name, List<RouteStop> stops) {

    public Train {
        if (id == null || id.isBlank()) {
            throw new IllegalArgumentException("Id-ul trenului nu poate fi gol");
        }
        if (name != null && name.isBlank()) {
            throw new IllegalArgumentException("Numele trenului nu poate fi doar spații (poate lipsi)");
        }
        if (stops == null) {
            throw new IllegalArgumentException("Traseul nu poate fi null");
        }
        id = id.trim();
        name = name == null ? null : name.trim();
        stops = List.copyOf(stops);
        validateRoute(stops);
    }

    private static void validateRoute(List<RouteStop> stops) {
        if (stops.size() < 2) {
            throw new IllegalArgumentException("Traseul trebuie să aibă cel puțin 2 opriri");
        }
        int last = stops.size() - 1;
        DayTime previousDeparture = null;
        for (int i = 0; i <= last; i++) {
            RouteStop stop = stops.get(i);
            if (stop.seq() != i + 1) {
                throw new IllegalArgumentException(
                        "Opririle trebuie numerotate 1.." + stops.size()
                                + " în ordine; la poziția " + (i + 1) + " este seq " + stop.seq());
            }
            if (i == 0 && stop.hasArrival()) {
                throw new IllegalArgumentException("Prima oprire nu poate avea sosire");
            }
            if (i == last && stop.hasDeparture()) {
                throw new IllegalArgumentException("Ultima oprire nu poate avea plecare");
            }
            if (i == 0 && !stop.hasDeparture()) {
                throw new IllegalArgumentException("Prima oprire trebuie să aibă plecare");
            }
            if (i == last && !stop.hasArrival()) {
                throw new IllegalArgumentException("Ultima oprire trebuie să aibă sosire");
            }
            if (i > 0 && i < last && (!stop.hasArrival() || !stop.hasDeparture())) {
                throw new IllegalArgumentException(
                        "Oprirea intermediară seq " + stop.seq() + " trebuie să aibă sosire și plecare");
            }
            if (previousDeparture != null && stop.arrival().compareTo(previousDeparture) < 0) {
                throw new IllegalArgumentException(
                        "Sosirea la seq " + stop.seq() + " este înaintea plecării anterioare");
            }
            if (stop.hasDeparture()) {
                previousDeparture = stop.departure();
            }
        }
    }

    /** Oprirea cu seq-ul dat (1..n). */
    public RouteStop stopAt(int seq) {
        if (seq < 1 || seq > stops.size()) {
            throw new IllegalArgumentException("seq invalid: " + seq);
        }
        return stops.get(seq - 1);
    }

    /** seq-ul opririi în gara dată, sau -1 dacă trenul nu trece prin ea. */
    public int seqOfStation(String stationId) {
        for (RouteStop s : stops) {
            if (s.stationId().equals(stationId)) {
                return s.seq();
            }
        }
        return -1;
    }

    /** Oprirea pentru gara dată, dacă trenul trece prin ea. */
    public Optional<RouteStop> stopAtStation(String stationId) {
        if (stationId == null) {
            return Optional.empty();
        }
        for (RouteStop s : stops) {
            if (s.stationId().equals(stationId)) {
                return Optional.of(s);
            }
        }
        return Optional.empty();
    }

    public boolean isFirstStop(int seq) {
        return seq == 1;
    }

    public boolean isLastStop(int seq) {
        return seq == stops.size();
    }

}