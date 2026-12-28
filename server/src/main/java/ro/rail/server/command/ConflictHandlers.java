package ro.rail.server.command;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.List;
import ro.rail.common.model.Conflict;
import ro.rail.common.protocol.Operation;
import ro.rail.server.service.ConflictSource;
import ro.rail.server.service.SimulationService;

/**
 * Handlerul pentru {@code LIST_CONFLICTS}.
 *
 * <p>Cerere: {@code {}} (conflictele zilei curente) sau cu filtre opționale
 * {@code {"date":"2026-12-28","station":"PLO","train":"T2"}}. Răspuns:
 * {@code {"date":"2026-12-28","count":1,"conflicts":[...]}}, conflictele fiind în ordinea detectării (vezi
 * {@link ConflictJson#of}). Permisiunea {@code VIEW_NETWORK} o verifică dispecerul; citirea nu modifică nimic.
 */
public final class ConflictHandlers {

    private ConflictHandlers() {
    }

    public static void register(CommandDispatcher dispatcher, SimulationService simulation, ConflictSource source) {
        dispatcher.register(Operation.LIST_CONFLICTS, (request, connection) -> {
            JsonObject params = request.params();
            String dateText = Params.optString(params, "date");
            String station = trimmedOrNull(Params.optString(params, "station"));
            String train = trimmedOrNull(Params.optString(params, "train"));

            LocalDate date = dateText == null ? simulation.currentDate() : parseDate(dateText);
            List<Conflict> conflicts = source.conflictsOn(date).stream()
                    .filter(c -> station == null || c.stationId().equals(station))
                    .filter(c -> train == null || c.trainId().equals(train))
                    .toList();

            JsonArray array = new JsonArray();
            conflicts.forEach(c -> array.add(ConflictJson.of(c)));
            JsonObject data = new JsonObject();
            data.addProperty("date", date.toString());
            data.addProperty("count", conflicts.size());
            data.add("conflicts", array);
            return data;
        });
    }

    private static LocalDate parseDate(String text) {
        try {
            return LocalDate.parse(text.trim());
        } catch (DateTimeParseException e) {
            throw CommandException.validation("Data \"" + text + "\" nu este validă; formatul este AAAA-LL-ZZ");
        }
    }

    private static String trimmedOrNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }
}