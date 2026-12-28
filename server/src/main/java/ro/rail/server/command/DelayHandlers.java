package ro.rail.server.command;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import ro.rail.common.protocol.Operation;
import ro.rail.server.auth.Session;
import ro.rail.server.service.DelayOutcome;
import ro.rail.server.service.SimulationService;

/**
 * Handlerul pentru {@code ADD_DELAY}.
 *
 * <p>Cerere: {@code {"train":"IR1621","station":"BRV","minutes":15}}. Răspuns: orarul recalculat al
 * trenului (vezi {@link RunJson#of}), {@code "event"} cu întârzierea înregistrată și {@code "conflicts"}, lista
 * conflictelor nou apărute (vezi {@link ConflictJson#of}; pot privi și alte trenuri). Permisiunea
 * {@code ENTER_DELAY} o verifică dispecerul înainte de handler; validările de domeniu și tranzacția sunt în
 * {@link SimulationService#addDelay}.
 */
public final class DelayHandlers {

    private DelayHandlers() {
    }

    public static void register(CommandDispatcher dispatcher, SimulationService simulation) {
        dispatcher.register(Operation.ADD_DELAY, (request, connection) -> {
            JsonObject params = request.params();
            String train = Params.requireString(params, "train");
            String station = Params.requireString(params, "station");
            int minutes = Params.requireInt(params, "minutes");
            Session session = CommandDispatcher.sessionOf(connection);
            if (session == null) {
                throw new CommandException(ro.rail.common.protocol.ErrorCode.AUTH_REQUIRED,
                        "Autentificați-vă mai întâi");
            }

            DelayOutcome outcome = simulation.addDelay(train, station, minutes, session.userId());

            JsonObject data = RunJson.of(outcome.run());
            JsonObject event = new JsonObject();
            event.addProperty("seq", outcome.event().seq());
            event.addProperty("station", outcome.event().stationId());
            event.addProperty("minutes", outcome.event().minutes());
            event.addProperty("type", outcome.event().type().name());
            data.add("event", event);
            JsonArray conflicts = new JsonArray();
            outcome.conflicts().forEach(c -> conflicts.add(ConflictJson.of(c)));
            data.add("conflicts", conflicts);
            return data;
        });
    }
}