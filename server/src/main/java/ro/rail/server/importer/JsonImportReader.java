package ro.rail.server.importer;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;
import java.io.IOException;
import java.io.Reader;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import ro.rail.server.importer.ImportBundle.StationData;
import ro.rail.server.importer.ImportBundle.StopData;
import ro.rail.server.importer.ImportBundle.TrainData;

/**
 * Citește fișierul JSON de import într-un {@link ImportBundle}. Formatul:
 *
 * <pre>
 * {
 *   "stations": [ { "id": "BRV", "name": "Brașov", "platforms": 4 } ],
 *   "trains": [ { "id": "IR1621", "name": "Intercity",
 *                 "stops": [ { "station": "BRV", "arrival": null, "departure": "08:00" },
 *                            { "station": "BUC", "arrival": "10:30", "departure": null } ] } ]
 * }
 * </pre>
 *
 * Aici se verifică doar forma (JSON valid, tipurile câmpurilor). Regulile de conținut
 * (referințe, ordine, ore) le verifică {@link DataValidator}.
 */
public final class JsonImportReader {

    public ImportBundle readFile(Path file) {
        try (Reader reader = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
            return read(reader);
        } catch (IOException e) {
            throw new ImportException("Fișierul " + file + " nu a putut fi citit: " + e.getMessage());
        }
    }

    public ImportBundle readString(String json) {
        return read(new StringReader(json));
    }

    public ImportBundle read(Reader reader) {
        JsonElement root;
        try {
            root = JsonParser.parseReader(reader);
        } catch (JsonParseException e) {
            throw new ImportException("Fișier JSON invalid: " + e.getMessage());
        }
        List<ValidationError> errors = new ArrayList<>();
        if (root == null || !root.isJsonObject()) {
            throw new ImportException("Fișierul trebuie să conțină un obiect JSON cu \"stations\" și \"trains\"");
        }
        JsonObject obj = root.getAsJsonObject();
        List<StationData> stations = new ArrayList<>();
        List<TrainData> trains = new ArrayList<>();

        JsonArray stationArray = array(obj, "stations", "stations", errors);
        if (stationArray != null) {
            for (int i = 0; i < stationArray.size(); i++) {
                String at = "stations[" + i + "]";
                JsonObject s = object(stationArray.get(i), at, errors);
                if (s != null) {
                    stations.add(new StationData(text(s, "id", at, errors), text(s, "name", at, errors),
                            integer(s, "platforms", at, errors)));
                }
            }
        }
        JsonArray trainArray = array(obj, "trains", "trains", errors);
        if (trainArray != null) {
            for (int i = 0; i < trainArray.size(); i++) {
                String at = "trains[" + i + "]";
                JsonObject t = object(trainArray.get(i), at, errors);
                if (t == null) {
                    continue;
                }
                List<StopData> stops = new ArrayList<>();
                JsonArray stopArray = array(t, "stops", at + ".stops", errors);
                if (stopArray != null) {
                    for (int j = 0; j < stopArray.size(); j++) {
                        String sa = at + ".stops[" + (j + 1) + "]";
                        JsonObject st = object(stopArray.get(j), sa, errors);
                        if (st != null) {
                            stops.add(new StopData(text(st, "station", sa, errors),
                                    text(st, "arrival", sa, errors), text(st, "departure", sa, errors)));
                        }
                    }
                }
                trains.add(new TrainData(text(t, "id", at, errors), text(t, "name", at, errors), stops));
            }
        }
        if (!errors.isEmpty()) {
            throw new ImportException("Fișierul de import nu are forma așteptată (" + errors.size() + " erori)", errors);
        }
        return new ImportBundle(stations, trains);
    }

    private static JsonArray array(JsonObject parent, String key, String path, List<ValidationError> errors) {
        JsonElement e = parent.get(key);
        if (e == null || e.isJsonNull()) {
            errors.add(new ValidationError(path, "Lipsește lista \"" + key + "\""));
            return null;
        }
        if (!e.isJsonArray()) {
            errors.add(new ValidationError(path, "\"" + key + "\" trebuie să fie o listă"));
            return null;
        }
        return e.getAsJsonArray();
    }

    private static JsonObject object(JsonElement e, String path, List<ValidationError> errors) {
        if (e == null || !e.isJsonObject()) {
            errors.add(new ValidationError(path, "Elementul trebuie să fie un obiect"));
            return null;
        }
        return e.getAsJsonObject();
    }

    /** Text sau {@code null} dacă lipsește / e null; orice alt tip e eroare. */
    private static String text(JsonObject o, String key, String path, List<ValidationError> errors) {
        JsonElement e = o.get(key);
        if (e == null || e.isJsonNull()) {
            return null;
        }
        if (e.isJsonPrimitive() && e.getAsJsonPrimitive().isString()) {
            return e.getAsString();
        }
        errors.add(new ValidationError(path + "." + key, "Câmpul trebuie să fie text"));
        return null;
    }

    /** Număr întreg sau {@code null} dacă lipsește / e null; orice alt tip e eroare. */
    private static Integer integer(JsonObject o, String key, String path, List<ValidationError> errors) {
        JsonElement e = o.get(key);
        if (e == null || e.isJsonNull()) {
            return null;
        }
        if (e.isJsonPrimitive()) {
            JsonPrimitive p = e.getAsJsonPrimitive();
            if (p.isNumber()) {
                try {
                    return new java.math.BigDecimal(p.getAsString()).intValueExact();
                } catch (ArithmeticException | NumberFormatException ignored) {
                    // cade în eroarea de mai jos
                }
            }
        }
        errors.add(new ValidationError(path + "." + key, "Câmpul trebuie să fie un număr întreg"));
        return null;
    }
}