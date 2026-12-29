package ro.rail.client.ui;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.io.PrintStream;
import java.util.Objects;
import ro.rail.common.protocol.ErrorCode;
import ro.rail.common.protocol.Operation;
import ro.rail.common.protocol.Response;

/**
 * Afișează răspunsurile serverului pe înțelesul utilizatorului: tabele pentru liste, rânduri scurte pentru
 * confirmări și mesaje de eroare clare. Nu calculează nimic: arată exact ce a trimis serverul.
 * Succesele încep cu {@code [OK]}, erorile cu {@code [EROARE]}; totul iese pe același flux, ca ordinea să
 * rămână cea firească.
 */
public final class ResponsePrinter {

    private static final String DASH = "-";

    private final PrintStream out;
    private final Gson gson = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();

    public ResponsePrinter(PrintStream out) {
        this.out = Objects.requireNonNull(out, "out");
    }

    /** Afișează succesul sau eroarea unui răspuns. */
    public void show(Operation operation, Response response) {
        if (response.isOk()) {
            success(operation, response.data() == null ? new JsonObject() : response.data());
        } else {
            error(operation, response);
        }
    }

    public void info(String message) {
        out.println(message);
    }

    public void error(String message) {
        out.println();
        out.println("[EROARE] " + message);
    }

    public void error(Operation operation, Response response) {
        String message = response.message() == null || response.message().isBlank()
                ? "Operația a eșuat" : response.message();
        error(message + " (" + response.code() + ")");
        if (response.code() == ErrorCode.AUTH_REQUIRED && operation != Operation.LOGIN) {
            out.println("Sesiunea nu mai este valabilă; autentificați-vă din nou.");
        }
    }

    public void success(Operation operation, JsonObject data) {
        out.println();
        switch (operation) {
            case LOGIN -> out.println("[OK] Autentificat ca " + text(data, "username") + " (" + text(data, "role") + ").");
            case LOGOUT -> out.println("[OK] Ați fost deconectat.");
            case LIST_STATIONS -> stations(data);
            case GET_STATION -> station(data);
            case LIST_TRAINS -> trains(data);
            case GET_TRAIN -> train(data);
            case GET_ROUTE -> route(data);
            case GET_SCHEDULE -> run(data);
            case ADD_DELAY -> delay(data);
            case LIST_CONFLICTS -> conflicts(data);
            case GET_OCCUPANCY -> occupancy(data);
            case ADVANCE_DAY -> out.println("[OK] Ziua simulării este acum " + text(data, "date")
                    + ". Conflicte de capacitate în ziua nouă: " + number(data, "conflicts") + ".");
            case LIST_USERS -> users(data);
            case GENERATE_REPORT -> report(data);
            default -> generic(data);
        }
    }

    // ---- gări și trenuri ---------------------------------------------------------------------------

    private void stations(JsonObject data) {
        JsonArray array = array(data, "stations");
        out.println("Gări (" + array.size() + "):");
        TextTable table = new TextTable("Cod", "Gară", "Linii").alignRight(2);
        for (JsonElement e : array) {
            JsonObject s = e.getAsJsonObject();
            table.add(text(s, "id"), text(s, "name"), s.has("capacity") ? number(s, "capacity") : number(s, "platforms"));
        }
        out.print(table.render());
    }

    private void station(JsonObject data) {
        out.println("Gara " + text(data, "name") + " (" + text(data, "id") + "): " + number(data, "platforms") + " linii.");
    }

    private void trains(JsonObject data) {
        JsonArray array = array(data, "trains");
        out.println("Circulația trenurilor la " + text(data, "date") + ": " + array.size() + " trenuri, "
                + number(data, "delayed") + " cu întârziere.");
        TextTable table = new TextTable("Tren", "Nume", "Traseu", "Plecare", "Sosire", "Opriri", "Întârz. sosire",
                "Întârz. max", "Stare").alignRight(5, 6, 7);
        for (JsonElement e : array) {
            JsonObject t = e.getAsJsonObject();
            table.add(text(t, "id"), text(t, "name"), text(t, "from") + " -> " + text(t, "to"),
                    text(t, "departure"), text(t, "arrival"), number(t, "stops"),
                    delay(t, "delay"), delay(t, "maxDelay"), status(text(t, "status")));
        }
        out.print(table.render());
    }

    private void train(JsonObject data) {
        out.println("Trenul " + text(data, "id") + " (" + text(data, "name") + ") - traseul planificat:");
        TextTable table = new TextTable("Nr", "Gară", "Sosire", "Plecare").alignRight(0);
        for (JsonElement e : array(data, "stops")) {
            JsonObject s = e.getAsJsonObject();
            table.add(number(s, "seq"), text(s, "station"), text(s, "arrival"), text(s, "departure"));
        }
        out.print(table.render());
    }

    private void route(JsonObject data) {
        out.println("Traseul trenului " + text(data, "train") + " (" + text(data, "name") + "):");
        if (data.has("circulatesToday") && !data.get("circulatesToday").getAsBoolean()) {
            out.println("Trenul nu circulă în ziua curentă; se arată doar orarul planificat.");
        }
        TextTable table = new TextTable("Nr", "Gară", "Linii", "Sosire", "Plecare", "Sosire efectivă",
                "Plecare efectivă", "Întârziere").alignRight(0, 2, 7);
        for (JsonElement e : array(data, "stops")) {
            JsonObject s = e.getAsJsonObject();
            table.add(number(s, "seq"), text(s, "station") + " " + textOr(s, "stationName", ""),
                    number(s, "capacity"), text(s, "arrival"), text(s, "departure"),
                    text(s, "actualArrival"), text(s, "actualDeparture"), delay(s, "delay"));
        }
        out.print(table.render());
    }

    // ---- orar, întârzieri, conflicte ---------------------------------------------------------------

    private void run(JsonObject data) {
        out.println("Orarul trenului " + text(data, "train") + " la " + text(data, "date")
                + " - întârziere la destinație: " + delay(data, "delay"));
        runTable(data);
    }

    private void runTable(JsonObject data) {
        TextTable table = new TextTable("Nr", "Gară", "Sosire plan.", "Plecare plan.", "Sosire efectivă",
                "Plecare efectivă", "Întârziere").alignRight(0, 6);
        for (JsonElement e : array(data, "stops")) {
            JsonObject s = e.getAsJsonObject();
            table.add(number(s, "seq"), text(s, "station"), text(s, "plannedArrival"), text(s, "plannedDeparture"),
                    text(s, "actualArrival"), text(s, "actualDeparture"), delay(s, "delay"));
        }
        out.print(table.render());
    }

    private void delay(JsonObject data) {
        JsonObject event = data.has("event") && data.get("event").isJsonObject() ? data.getAsJsonObject("event") : null;
        if (event != null) {
            out.println("[OK] Întârziere de " + number(event, "minutes") + " min înregistrată pentru trenul "
                    + text(data, "train") + " la gara " + text(event, "station") + ".");
        } else {
            out.println("[OK] Întârziere înregistrată pentru trenul " + text(data, "train") + ".");
        }
        out.println();
        run(data);
        JsonArray conflicts = array(data, "conflicts");
        if (conflicts.size() > 0) {
            out.println();
            out.println("ATENȚIE: întârzierea a provocat " + conflicts.size()
                    + " conflict(e) de capacitate, rezolvate de server:");
            conflictTable(conflicts);
        }
    }

    private void conflicts(JsonObject data) {
        JsonArray array = array(data, "conflicts");
        if (array.size() == 0) {
            out.println("Niciun conflict de capacitate pe " + text(data, "date") + ".");
            return;
        }
        out.println("Conflicte de capacitate pe " + text(data, "date") + " (" + array.size() + "):");
        conflictTable(array);
    }

    private void conflictTable(JsonArray array) {
        TextTable table = new TextTable("Gară", "Tren", "Oprire", "Ora dorită", "Ora acordată",
                "Întârziere suplimentară").alignRight(2, 5);
        for (JsonElement e : array) {
            JsonObject c = e.getAsJsonObject();
            table.add(text(c, "station"), text(c, "train"), number(c, "seq"), text(c, "wanted"),
                    text(c, "granted"), number(c, "extraDelay") + " min");
        }
        out.print(table.render());
    }

    private void occupancy(JsonObject data) {
        out.println("Gara " + text(data, "name") + " (" + text(data, "station") + ") la " + text(data, "time") + ": "
                + number(data, "occupied") + " din " + number(data, "capacity") + " linii ocupate, "
                + number(data, "free") + " libere.");
        JsonArray trains = array(data, "trains");
        if (trains.size() == 0) {
            out.println("Niciun tren nu oprește în această gară azi.");
            return;
        }
        TextTable table = new TextTable("Tren", "Sosire", "Plecare", "Întârziere", "În gară").alignRight(3);
        for (JsonElement e : trains) {
            JsonObject t = e.getAsJsonObject();
            table.add(text(t, "train"), text(t, "actualArrival"), text(t, "actualDeparture"), delay(t, "delay"),
                    t.has("present") && t.get("present").getAsBoolean() ? "da" : "nu");
        }
        out.print(table.render());
    }

    // ---- utilizatori, rapoarte, rest ---------------------------------------------------------------

    private void users(JsonObject data) {
        JsonArray array = array(data, "users");
        out.println("Utilizatori (" + array.size() + "):");
        TextTable table = new TextTable("Id", "Utilizator", "Rol", "Activ").alignRight(0);
        for (JsonElement e : array) {
            JsonObject u = e.getAsJsonObject();
            table.add(number(u, "id"), text(u, "username"), text(u, "role"),
                    u.has("active") && u.get("active").getAsBoolean() ? "da" : "nu");
        }
        out.print(table.render());
    }

    private void report(JsonObject data) {
        if (data.has("path") && !data.get("path").isJsonNull()) {
            out.println("[OK] Raport generat: " + text(data, "path"));
        } else {
            generic(data);
        }
    }

    private void generic(JsonObject data) {
        out.println("[OK]");
        if (data.size() > 0) {
            out.println(gson.toJson(data));
        }
    }

    // ---- câmpuri -----------------------------------------------------------------------------------

    private static String text(JsonObject o, String key) {
        return textOr(o, key, DASH);
    }

    private static String textOr(JsonObject o, String key, String fallback) {
        JsonElement e = o.get(key);
        if (e == null || e.isJsonNull()) {
            return fallback;
        }
        return e.isJsonPrimitive() ? e.getAsString() : e.toString();
    }

    private static String number(JsonObject o, String key) {
        return text(o, key);
    }

    private static JsonArray array(JsonObject o, String key) {
        JsonElement e = o.get(key);
        return e != null && e.isJsonArray() ? e.getAsJsonArray() : new JsonArray();
    }

    /** Întârzierea în minute: „+10 min” sau „-” când nu există. */
    private static String delay(JsonObject o, String key) {
        JsonElement e = o.get(key);
        if (e == null || e.isJsonNull() || !e.isJsonPrimitive()) {
            return DASH;
        }
        int minutes = e.getAsInt();
        return minutes > 0 ? "+" + minutes + " min" : DASH;
    }

    private static String status(String code) {
        return switch (code) {
            case "ON_TIME" -> "la timp";
            case "DELAYED" -> "ÎNTÂRZIAT";
            case "NO_RUN" -> "nu circulă azi";
            default -> code;
        };
    }
}