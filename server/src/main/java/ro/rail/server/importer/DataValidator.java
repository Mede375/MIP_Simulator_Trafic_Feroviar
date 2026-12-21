package ro.rail.server.importer;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import ro.rail.common.model.DayTime;
import ro.rail.server.importer.ImportBundle.StationData;
import ro.rail.server.importer.ImportBundle.StopData;
import ro.rail.server.importer.ImportBundle.TrainData;

/**
 * Validează întregul {@link ImportBundle} ÎNAINTE de orice scriere în baza de date și întoarce toate
 * erorile găsite (lista goală = date valide).
 *
 * <p>Reguli: id-uri nevide și unice; numele gării unic și nevid; peroane &ge; 1; tren cu cel puțin 2
 * opriri; fiecare gară apare cel mult o dată într-un traseu și există în fișier; prima oprire are doar
 * plecare, ultima doar sosire, cele intermediare ambele; ore valide HH:MM (00:00–23:59); sosire &le;
 * plecare la aceeași oprire; timpul crește strict între opriri (sosirea de la o oprire este strict după
 * plecarea de la precedenta).
 */
public final class DataValidator {

    public List<ValidationError> validate(ImportBundle bundle) {
        List<ValidationError> errors = new ArrayList<>();
        if (bundle == null) {
            errors.add(new ValidationError("$", "Datele de import lipsesc"));
            return errors;
        }
        Set<String> stationIds = validateStations(bundle.stations(), errors);
        validateTrains(bundle.trains(), stationIds, errors);
        return errors;
    }

    private Set<String> validateStations(List<StationData> stations, List<ValidationError> errors) {
        Set<String> ids = new HashSet<>();
        Set<String> names = new HashSet<>();
        for (int i = 0; i < stations.size(); i++) {
            StationData s = stations.get(i);
            String where = "stations[" + i + "]";
            if (s == null) {
                errors.add(new ValidationError(where, "Gara lipsește"));
                continue;
            }
            if (isBlank(s.id())) {
                errors.add(new ValidationError(where + ".id", "Id-ul gării nu poate fi gol"));
            } else {
                where = "stations[" + s.id().trim() + "]";
                if (!ids.add(s.id().trim())) {
                    errors.add(new ValidationError(where + ".id", "Id de gară duplicat: " + s.id().trim()));
                }
            }
            if (isBlank(s.name())) {
                errors.add(new ValidationError(where + ".name", "Numele gării nu poate fi gol"));
            } else if (!names.add(s.name().trim().toLowerCase())) {
                errors.add(new ValidationError(where + ".name", "Nume de gară duplicat: " + s.name().trim()));
            }
            if (s.platforms() == null) {
                errors.add(new ValidationError(where + ".platforms", "Numărul de peroane lipsește"));
            } else if (s.platforms() < 1) {
                errors.add(new ValidationError(where + ".platforms",
                        "Gara trebuie să aibă cel puțin un peron (găsit " + s.platforms() + ")"));
            }
        }
        return ids;
    }

    private void validateTrains(List<TrainData> trains, Set<String> stationIds, List<ValidationError> errors) {
        Set<String> trainIds = new HashSet<>();
        for (int i = 0; i < trains.size(); i++) {
            TrainData t = trains.get(i);
            String where = "trains[" + i + "]";
            if (t == null) {
                errors.add(new ValidationError(where, "Trenul lipsește"));
                continue;
            }
            if (isBlank(t.id())) {
                errors.add(new ValidationError(where + ".id", "Id-ul trenului nu poate fi gol"));
            } else {
                where = "trains[" + t.id().trim() + "]";
                if (!trainIds.add(t.id().trim())) {
                    errors.add(new ValidationError(where + ".id", "Id de tren duplicat: " + t.id().trim()));
                }
            }
            if (t.name() != null && t.name().isBlank()) {
                errors.add(new ValidationError(where + ".name", "Numele trenului nu poate fi doar spații (poate lipsi)"));
            }
            validateRoute(t, where, stationIds, errors);
        }
    }

    private void validateRoute(TrainData train, String where, Set<String> stationIds, List<ValidationError> errors) {
        List<StopData> stops = train.stops();
        if (stops.size() < 2) {
            errors.add(new ValidationError(where + ".stops",
                    "Traseul trebuie să aibă cel puțin 2 opriri (găsit " + stops.size() + ")"));
        }
        Map<String, Integer> firstSeen = new HashMap<>();
        DayTime previousDeparture = null;
        int last = stops.size() - 1;
        for (int i = 0; i <= last; i++) {
            StopData s = stops.get(i);
            String at = where + ".stops[" + (i + 1) + "]";
            if (s == null) {
                errors.add(new ValidationError(at, "Oprirea lipsește"));
                continue;
            }
            if (isBlank(s.stationId())) {
                errors.add(new ValidationError(at + ".station", "Gara opririi nu poate fi goală"));
            } else {
                String sid = s.stationId().trim();
                if (!stationIds.contains(sid)) {
                    errors.add(new ValidationError(at + ".station", "Gară inexistentă: " + sid));
                }
                Integer before = firstSeen.putIfAbsent(sid, i + 1);
                if (before != null) {
                    errors.add(new ValidationError(at + ".station",
                            "Gara " + sid + " apare de două ori în traseu (opririle " + before + " și " + (i + 1) + ")"));
                }
            }

            boolean first = i == 0;
            boolean isLast = i == last && last > 0;
            boolean hasArr = !isBlank(s.arrival());
            boolean hasDep = !isBlank(s.departure());
            if (first && hasArr) {
                errors.add(new ValidationError(at + ".arrival", "Prima oprire nu poate avea sosire"));
            }
            if (isLast && hasDep) {
                errors.add(new ValidationError(at + ".departure", "Ultima oprire nu poate avea plecare"));
            }
            if (first && !hasDep) {
                errors.add(new ValidationError(at + ".departure", "Prima oprire trebuie să aibă plecare"));
            }
            if (isLast && !hasArr) {
                errors.add(new ValidationError(at + ".arrival", "Ultima oprire trebuie să aibă sosire"));
            }
            if (!first && !isLast) {
                if (!hasArr) {
                    errors.add(new ValidationError(at + ".arrival", "Oprirea intermediară trebuie să aibă sosire"));
                }
                if (!hasDep) {
                    errors.add(new ValidationError(at + ".departure", "Oprirea intermediară trebuie să aibă plecare"));
                }
            }

            DayTime arrival = hasArr ? parse(s.arrival(), at + ".arrival", errors) : null;
            DayTime departure = hasDep ? parse(s.departure(), at + ".departure", errors) : null;

            if (arrival != null && departure != null && arrival.compareTo(departure) > 0) {
                errors.add(new ValidationError(at, "Sosirea (" + arrival.format()
                        + ") este după plecare (" + departure.format() + ")"));
            }
            if (arrival != null && previousDeparture != null && arrival.compareTo(previousDeparture) <= 0) {
                errors.add(new ValidationError(at + ".arrival", "Sosirea (" + arrival.format()
                        + ") trebuie să fie strict după plecarea anterioară (" + previousDeparture.format() + ")"));
            }
            if (departure != null) {
                previousDeparture = departure;
            } else if (arrival != null) {
                previousDeparture = arrival;
            }
        }
    }

    private static DayTime parse(String text, String path, List<ValidationError> errors) {
        String t = text.trim();
        if (!t.matches("\\d{1,2}:\\d{2}")) {
            errors.add(new ValidationError(path, "Oră invalidă \"" + t + "\" (format HH:MM)"));
            return null;
        }
        int hour = Integer.parseInt(t.substring(0, t.indexOf(':')));
        int minute = Integer.parseInt(t.substring(t.indexOf(':') + 1));
        if (hour > 23 || minute > 59) {
            errors.add(new ValidationError(path, "Oră invalidă \"" + t + "\" (00:00–23:59)"));
            return null;
        }
        return DayTime.of(hour, minute);
    }

    private static boolean isBlank(String s) {
        return s == null || s.isBlank();
    }
}