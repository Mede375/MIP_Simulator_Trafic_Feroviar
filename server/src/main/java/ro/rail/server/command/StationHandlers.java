package ro.rail.server.command;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.util.List;
import ro.rail.common.model.Station;
import ro.rail.common.protocol.Operation;
import ro.rail.server.service.NetworkService;

/**
 * Handlerele pentru gări: {@code LIST_STATIONS}, {@code GET_STATION} (permisiunea {@code VIEW_NETWORK}) și
 * {@code CREATE_STATION}, {@code UPDATE_STATION}, {@code DELETE_STATION} (permisiunea {@code EDIT_NETWORK}).
 * Permisiunile le verifică dispecerul; validările și tranzacțiile sunt în {@link NetworkService}.
 *
 * <p>O gară în JSON: {@code {"id":"BRV","name":"Brașov","platforms":4,"capacity":4}}, unde {@code platforms}
 * este numărul de linii, adică capacitatea gării; aceeași valoare apare și ca {@code capacity}, pentru
 * clienții care caută capacitatea explicit.
 */
public final class StationHandlers {

    private StationHandlers() {
    }

    public static void register(CommandDispatcher dispatcher, NetworkService network) {
        dispatcher.register(Operation.LIST_STATIONS, (request, connection) -> {
            List<Station> stations = network.listStations();
            JsonArray array = new JsonArray();
            stations.forEach(s -> array.add(json(s)));
            JsonObject data = new JsonObject();
            data.addProperty("count", stations.size());
            data.add("stations", array);
            return data;
        });

        dispatcher.register(Operation.GET_STATION, (request, connection) ->
                json(network.getStation(Params.requireString(request.params(), "id"))));

        dispatcher.register(Operation.CREATE_STATION, (request, connection) -> {
            JsonObject p = request.params();
            return json(network.createStation(
                    Params.requireString(p, "id"),
                    Params.requireString(p, "name"),
                    Params.requireInt(p, "platforms")));
        });

        dispatcher.register(Operation.UPDATE_STATION, (request, connection) -> {
            JsonObject p = request.params();
            return json(network.updateStation(
                    Params.requireString(p, "id"),
                    Params.optString(p, "name"),
                    Params.optInt(p, "platforms")));
        });

        dispatcher.register(Operation.DELETE_STATION, (request, connection) -> {
            String id = Params.requireString(request.params(), "id").trim();
            network.deleteStation(id);
            JsonObject data = new JsonObject();
            data.addProperty("deleted", id);
            return data;
        });
    }

    static JsonObject json(Station station) {
        JsonObject o = new JsonObject();
        o.addProperty("id", station.id());
        o.addProperty("name", station.name());
        o.addProperty("platforms", station.platforms());
        o.addProperty("capacity", station.platforms());
        return o;
    }
}