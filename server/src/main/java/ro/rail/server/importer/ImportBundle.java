package ro.rail.server.importer;

import java.util.List;

/**
 * Datele brute citite din fișierul de import, înainte de validare. Orele sunt text ("HH:MM") tocmai
 * pentru ca {@link DataValidator} să poată raporta TOATE erorile, nu doar prima (constructorii
 * modelului aruncă excepție la prima problemă).
 */
public record ImportBundle(List<StationData> stations, List<TrainData> trains) {

    public ImportBundle {
        stations = stations == null ? List.of() : List.copyOf(stations);
        trains = trains == null ? List.of() : List.copyOf(trains);
    }

    /** Gară din fișier. {@code platforms} este {@code null} dacă lipsește. */
    public record StationData(String id, String name, Integer platforms) {
    }

    /** Tren din fișier; numele este opțional. */
    public record TrainData(String id, String name, List<StopData> stops) {

        public TrainData {
            stops = stops == null ? List.of() : List.copyOf(stops);
        }
    }

    /** Oprire din traseu; {@code arrival}/{@code departure} sunt "HH:MM" sau {@code null}. */
    public record StopData(String stationId, String arrival, String departure) {
    }
}