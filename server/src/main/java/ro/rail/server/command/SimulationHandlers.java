package ro.rail.server.command;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import ro.rail.common.model.DayTime;
import ro.rail.common.model.RunStop;
import ro.rail.common.model.Station;
import ro.rail.common.model.TrainRun;
import ro.rail.common.protocol.Operation;
import ro.rail.server.service.NetworkService;
import ro.rail.server.service.SimulationService;

/**
 * Operațiile asupra zilei de simulare:
 * <ul>
 *   <li>{@code ADVANCE_DAY} (permisiunea {@code EDIT_NETWORK}), fără parametri: trece la ziua următoare, repune
 *       ceasul la 00:00 și rulează verificarea conflictelor pe ziua nouă. Răspuns:
 *       {@code {"date":"2026-11-17","conflicts":0}}.</li>
 *   <li>{@code GET_OCCUPANCY} (permisiunea {@code VIEW_NETWORK}) cu {@code {"station":"BUC"}} și opțional
 *       {@code "time":"HH:MM"} (implicit ora curentă a simulării): ocuparea liniilor gării. Răspuns:
 *       {@code {"station","name","capacity","time","occupied","free","trains":[{"train","actualArrival",
 *       "actualDeparture","delay","present"}]}}.</li>
 * </ul>
 * Regula de ocupare e cea din {@code docs/ocupare-linii-si-prioritate.md}: un tren ocupă o linie în
 * {@code [sosire, plecare)}, iar prima și ultima oprire ocupă câte un minut.
 */
public final class SimulationHandlers {

    private static final Pattern TIME = Pattern.compile("^(\\d{1,2}):(\\d{2})$");

    private SimulationHandlers() {
    }

    public static void register(CommandDispatcher dispatcher, NetworkService network, SimulationService simulation) {
        dispatcher.register(Operation.ADVANCE_DAY, (request, connection) -> {
            simulation.advanceDay();
            int conflicts = simulation.refreshAfterChange().size();
            JsonObject data = new JsonObject();
            data.addProperty("date", simulation.currentDate().toString());
            data.addProperty("conflicts", conflicts);
            return data;
        });

        dispatcher.register(Operation.GET_OCCUPANCY, (request, connection) -> {
            JsonObject p = request.params();
            Station station = network.getStation(Params.requireString(p, "station"));
            String timeText = Params.optString(p, "time");
            DayTime time = timeText == null ? simulation.now() : parseTime(timeText);
            return occupancy(station, time, simulation.runs());
        });
    }

    private static JsonObject occupancy(Station station, DayTime time, List<TrainRun> runs) {
        record Entry(String train, RunStop stop) { }
        List<Entry> entries = new ArrayList<>();
        for (TrainRun run : runs) {
            for (RunStop stop : run.stops()) {
                if (stop.stationId().equals(station.id())) {
                    entries.add(new Entry(run.train().id(), stop));
                }
            }
        }
        entries.sort(Comparator.comparing((Entry e) -> start(e.stop())).thenComparing(Entry::train));

        JsonArray trains = new JsonArray();
        int occupied = 0;
        for (Entry e : entries) {
            int from = start(e.stop()).getMinutes();
            int to = Math.max(endMinutes(e.stop()), from + 1);
            boolean present = from <= time.getMinutes() && time.getMinutes() < to;
            if (present) {
                occupied++;
            }
            JsonObject o = new JsonObject();
            o.addProperty("train", e.train());
            o.addProperty("actualArrival", e.stop().actualArrival() == null ? null : e.stop().actualArrival().format());
            o.addProperty("actualDeparture",
                    e.stop().actualDeparture() == null ? null : e.stop().actualDeparture().format());
            o.addProperty("delay", e.stop().delayMinutes());
            o.addProperty("present", present);
            trains.add(o);
        }
        JsonObject data = new JsonObject();
        data.addProperty("station", station.id());
        data.addProperty("name", station.name());
        data.addProperty("capacity", station.platforms());
        data.addProperty("time", time.format());
        data.addProperty("occupied", occupied);
        data.addProperty("free", Math.max(0, station.platforms() - occupied));
        data.add("trains", trains);
        return data;
    }

    private static DayTime start(RunStop stop) {
        return stop.actualArrival() != null ? stop.actualArrival() : stop.actualDeparture();
    }

    /** Sfârșitul ocupării, în minute (la ultima oprire: sosirea + 1; poate fi 1440, fără să iasă din zi). */
    private static int endMinutes(RunStop stop) {
        return stop.actualDeparture() != null ? stop.actualDeparture().getMinutes()
                : stop.actualArrival().getMinutes() + 1;
    }

    private static DayTime parseTime(String text) {
        Matcher m = TIME.matcher(text.trim());
        if (!m.matches()) {
            throw CommandException.validation("Ora trebuie să aibă forma HH:MM, primit: " + text);
        }
        int hour = Integer.parseInt(m.group(1));
        int minute = Integer.parseInt(m.group(2));
        if (hour > 23 || minute > 59) {
            throw CommandException.validation("Ora este în afara intervalului 00:00-23:59: " + text);
        }
        return DayTime.of(hour, minute);
    }
}