package ro.rail.server.command;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import ro.rail.common.model.DayTime;
import ro.rail.common.model.RouteStop;
import ro.rail.common.model.Train;
import ro.rail.common.protocol.Operation;
import ro.rail.server.service.NetworkService;

/**
 * Handlerele pentru trenuri și trasee: {@code GET_TRAIN} (permisiunea {@code VIEW_NETWORK}) și
 * {@code CREATE_TRAIN}, {@code UPDATE_TRAIN}, {@code DELETE_TRAIN} (permisiunea {@code EDIT_NETWORK}).
 * {@code LIST_TRAINS} vine odată cu situația circulației (T42).
 *
 * <p>Un tren în JSON: {@code {"id":"IR1621","name":"InterRegio","stops":[{"seq":1,"station":"BRV",
 * "arrival":null,"departure":"08:00"}, ...]}}. La cerere, {@code seq} nu se trimite: opririle se numerotează
 * în ordinea listei, iar orele sunt „HH:MM”.
 */
public final class TrainHandlers {

    private static final Pattern TIME = Pattern.compile("^([01]?\\d|2[0-3]):([0-5]\\d)$");

    private TrainHandlers() {
    }

    public static void register(CommandDispatcher dispatcher, NetworkService network) {
        dispatcher.register(Operation.GET_TRAIN, (request, connection) ->
                json(network.getTrain(Params.requireString(request.params(), "id"))));

        dispatcher.register(Operation.CREATE_TRAIN, (request, connection) -> {
            JsonObject p = request.params();
            List<RouteStop> route = parseRoute(p.get("stops"));
            if (route == null) {
                throw CommandException.validation("Câmpul \"stops\" este obligatoriu");
            }
            return json(network.createTrain(Params.requireString(p, "id"), Params.optString(p, "name"), route));
        });

        dispatcher.register(Operation.UPDATE_TRAIN, (request, connection) -> {
            JsonObject p = request.params();
            return json(network.updateTrain(Params.requireString(p, "id"), Params.optString(p, "name"),
                    parseRoute(p.get("stops"))));
        });

        dispatcher.register(Operation.DELETE_TRAIN, (request, connection) -> {
            String id = Params.requireString(request.params(), "id").trim();
            network.deleteTrain(id);
            JsonObject data = new JsonObject();
            data.addProperty("deleted", id);
            return data;
        });
    }

    /** @return opririle numerotate 1..n, sau {@code null} dacă câmpul lipsește */
    static List<RouteStop> parseRoute(JsonElement element) {
        if (element == null || element.isJsonNull()) {
            return null;
        }
        if (!element.isJsonArray()) {
            throw CommandException.validation("Câmpul \"stops\" trebuie să fie o listă de opriri");
        }
        List<RouteStop> route = new ArrayList<>();
        for (JsonElement e : element.getAsJsonArray()) {
            if (!e.isJsonObject()) {
                throw CommandException.validation("Fiecare oprire trebuie să fie un obiect cu station, arrival, departure");
            }
            JsonObject o = e.getAsJsonObject();
            route.add(new RouteStop(route.size() + 1, Params.requireString(o, "station").trim(),
                    time(o, "arrival"), time(o, "departure")));
        }
        return route;
    }

    private static DayTime time(JsonObject o, String field) {
        String text = Params.optString(o, field);
        if (text == null) {
            return null;
        }
        Matcher m = TIME.matcher(text.trim());
        if (!m.matches()) {
            throw CommandException.validation("Ora din \"" + field + "\" trebuie să fie HH:MM, primit: " + text);
        }
        return DayTime.of(Integer.parseInt(m.group(1)), Integer.parseInt(m.group(2)));
    }

    static JsonObject json(Train train) {
        JsonArray stops = new JsonArray();
        for (RouteStop s : train.stops()) {
            JsonObject o = new JsonObject();
            o.addProperty("seq", s.seq());
            o.addProperty("station", s.stationId());
            o.addProperty("arrival", s.arrival() == null ? null : s.arrival().format());
            o.addProperty("departure", s.departure() == null ? null : s.departure().format());
            stops.add(o);
        }
        JsonObject data = new JsonObject();
        data.addProperty("id", train.id());
        data.addProperty("name", train.name());
        data.add("stops", stops);
        return data;
    }
}