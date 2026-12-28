package ro.rail.server.command;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import ro.rail.common.model.DayTime;
import ro.rail.common.model.RunStop;
import ro.rail.common.model.TrainRun;

/** Reprezentarea JSON a unei circulații, pentru răspunsurile către client (orele sunt „HH:MM” sau null). */
public final class RunJson {

    private RunJson() {
    }

    /**
     * {@code {"train","date","delay":<la destinație>,"stops":[{"seq","station","plannedArrival",
     * "plannedDeparture","actualArrival","actualDeparture","delay"}]}}
     */
    public static JsonObject of(TrainRun run) {
        JsonArray stops = new JsonArray();
        for (RunStop s : run.stops()) {
            JsonObject o = new JsonObject();
            o.addProperty("seq", s.seq());
            o.addProperty("station", s.stationId());
            o.addProperty("plannedArrival", format(s.plannedArrival()));
            o.addProperty("plannedDeparture", format(s.plannedDeparture()));
            o.addProperty("actualArrival", format(s.actualArrival()));
            o.addProperty("actualDeparture", format(s.actualDeparture()));
            o.addProperty("delay", s.delayMinutes());
            stops.add(o);
        }
        JsonObject data = new JsonObject();
        data.addProperty("train", run.train().id());
        data.addProperty("date", run.date().toString());
        data.addProperty("delay", run.stops().get(run.stops().size() - 1).delayMinutes());
        data.add("stops", stops);
        return data;
    }

    private static String format(DayTime time) {
        return time == null ? null : time.format();
    }
}