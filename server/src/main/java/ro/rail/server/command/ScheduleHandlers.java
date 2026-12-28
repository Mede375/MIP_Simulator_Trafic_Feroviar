package ro.rail.server.command;

import com.google.gson.JsonObject;
import ro.rail.common.model.TrainRun;
import ro.rail.common.protocol.Operation;
import ro.rail.server.service.SimulationService;

/**
 * Handlerul pentru {@code GET_SCHEDULE}: orarul planificat și cel efectiv al unui tren în ziua curentă.
 *
 * <p>Cerere: {@code {"train":"IR1621"}}. Răspuns: {@link RunJson#of} (orele planificate, orele efective
 * recalculate și întârzierea pe fiecare oprire). Permisiunea {@code VIEW_NETWORK} o verifică dispecerul;
 * citirea nu modifică nimic (lock de citire).
 */
public final class ScheduleHandlers {

    private ScheduleHandlers() {
    }

    public static void register(CommandDispatcher dispatcher, SimulationService simulation) {
        dispatcher.register(Operation.GET_SCHEDULE, (request, connection) -> {
            String train = Params.requireString(request.params(), "train").trim();
            TrainRun run = simulation.run(train).orElseThrow(() -> CommandException.notFound(
                    "Trenul " + train + " nu are circulație în ziua curentă"));
            return RunJson.of(run);
        });
    }
}