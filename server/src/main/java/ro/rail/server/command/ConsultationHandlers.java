package ro.rail.server.command;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import ro.rail.common.model.DayTime;
import ro.rail.common.model.RouteStop;
import ro.rail.common.model.RunStop;
import ro.rail.common.model.Station;
import ro.rail.common.model.Train;
import ro.rail.common.model.TrainRun;
import ro.rail.common.protocol.Operation;
import ro.rail.server.service.DaySnapshot;
import ro.rail.server.service.NetworkService;
import ro.rail.server.service.SimulationService;

/**
 * Operațiile de consultare din protocol (permisiunea {@code VIEW_NETWORK}, verificată de dispecer; citirile
 * nu modifică nimic):
 * <ul>
 *   <li>{@code LIST_TRAINS}, fără parametri: situația curentă a circulației, adică toate trenurile cu
 *       întârzierea actuală: {@code {"date","count","delayed","trains":[{"id","name","from","to","departure",
 *       "arrival","stops","delay","maxDelay","status"}]}}. {@code departure} și {@code arrival} sunt orele
 *       planificate la capete, {@code delay} este întârzierea la destinație, {@code maxDelay} cea mai mare
 *       întârziere de pe traseu, iar {@code status} este {@code ON_TIME} sau {@code DELAYED} (respectiv
 *       {@code NO_RUN} dacă trenul nu are circulație în ziua curentă).</li>
 *   <li>{@code GET_ROUTE} cu {@code {"train":"IR1621"}}: traseul trenului, cu numele și capacitatea fiecărei
 *       gări ({@code platforms} = {@code capacity} = numărul de linii), orele planificate și, dacă trenul
 *       circulă în ziua curentă, orele efective și întârzierea pe fiecare oprire.</li>
 * </ul>
 * {@code LIST_STATIONS} și {@code GET_STATION} sunt în {@link StationHandlers}; capacitatea gării vine în
 * răspunsul lor.
 */
public final class ConsultationHandlers {

    private ConsultationHandlers() {
    }

    public static void register(CommandDispatcher dispatcher, NetworkService network, SimulationService simulation) {
        dispatcher.register(Operation.LIST_TRAINS, (request, connection) -> {
            // întâi starea zilei, apoi trenurile: un tren creat între cele două citiri apare cu NO_RUN, nu lipsește
            DaySnapshot day = simulation.snapshot();
            List<Train> trains = network.listTrains();
            JsonArray array = new JsonArray();
            int delayed = 0;
            for (Train train : trains) {
                JsonObject o = trainSummary(train, day.run(train.id()).orElse(null));
                if ("DELAYED".equals(o.get("status").getAsString())) {
                    delayed++;
                }
                array.add(o);
            }
            JsonObject data = new JsonObject();
            data.addProperty("date", day.date().toString());
            data.addProperty("count", trains.size());
            data.addProperty("delayed", delayed);
            data.add("trains", array);
            return data;
        });

        dispatcher.register(Operation.GET_ROUTE, (request, connection) -> {
            String id = Params.requireString(request.params(), "train").trim();
            Train train = network.getTrain(id);
            Map<String, Station> stations = new HashMap<>();
            network.listStations().forEach(s -> stations.put(s.id(), s));
            TrainRun run = simulation.run(train.id())
                    .filter(r -> r.stops().size() == train.stops().size()) // traseu schimbat chiar acum
                    .orElse(null);
            return route(train, stations, run);
        });
    }

    private static JsonObject trainSummary(Train train, TrainRun run) {
        RouteStop first = train.stops().get(0);
        RouteStop last = train.stops().get(train.stops().size() - 1);
        JsonObject o = new JsonObject();
        o.addProperty("id", train.id());
        o.addProperty("name", train.name());
        o.addProperty("from", first.stationId());
        o.addProperty("to", last.stationId());
        o.addProperty("departure", format(first.departure()));
        o.addProperty("arrival", format(last.arrival()));
        o.addProperty("stops", train.stops().size());
        if (run == null) {
            o.addProperty("delay", 0);
            o.addProperty("maxDelay", 0);
            o.addProperty("status", "NO_RUN");
        } else {
            int atDestination = run.stops().get(run.stops().size() - 1).delayMinutes();
            int max = run.stops().stream().mapToInt(RunStop::delayMinutes).max().orElse(0);
            o.addProperty("delay", atDestination);
            o.addProperty("maxDelay", max);
            o.addProperty("status", max > 0 ? "DELAYED" : "ON_TIME");
        }
        return o;
    }

    private static JsonObject route(Train train, Map<String, Station> stations, TrainRun run) {
        JsonArray stops = new JsonArray();
        for (RouteStop s : train.stops()) {
            Station station = stations.get(s.stationId());
            RunStop actual = run == null ? null : run.stopAt(s.seq());
            JsonObject o = new JsonObject();
            o.addProperty("seq", s.seq());
            o.addProperty("station", s.stationId());
            o.addProperty("stationName", station == null ? null : station.name());
            o.addProperty("platforms", station == null ? null : station.platforms());
            o.addProperty("capacity", station == null ? null : station.platforms());
            o.addProperty("arrival", format(s.arrival()));
            o.addProperty("departure", format(s.departure()));
            o.addProperty("actualArrival", actual == null ? null : format(actual.actualArrival()));
            o.addProperty("actualDeparture", actual == null ? null : format(actual.actualDeparture()));
            o.addProperty("delay", actual == null ? 0 : actual.delayMinutes());
            stops.add(o);
        }
        JsonObject data = new JsonObject();
        data.addProperty("train", train.id());
        data.addProperty("name", train.name());
        data.addProperty("circulatesToday", run != null);
        data.add("stops", stops);
        return data;
    }

    private static String format(DayTime time) {
        return time == null ? null : time.format();
    }
}