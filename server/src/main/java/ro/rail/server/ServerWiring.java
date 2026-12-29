package ro.rail.server;

import ro.rail.server.auth.AuthService;
import ro.rail.server.auth.AuthorizationService;
import ro.rail.server.auth.UserService;
import ro.rail.server.command.AuthHandlers;
import ro.rail.server.command.CommandDispatcher;
import ro.rail.server.command.ConflictHandlers;
import ro.rail.server.command.ConsultationHandlers;
import ro.rail.server.command.DelayHandlers;
import ro.rail.server.command.ReportHandlers;
import ro.rail.server.command.ScheduleHandlers;
import ro.rail.server.command.SimulationHandlers;
import ro.rail.server.command.StationHandlers;
import ro.rail.server.command.TrainHandlers;
import ro.rail.server.command.UserHandlers;
import ro.rail.server.report.ReportService;
import ro.rail.server.service.ConflictSource;
import ro.rail.server.service.NetworkService;
import ro.rail.server.service.SimulationService;

/** Înregistrează toate handlerele protocolului într-un singur loc, ca să nu rămână nicio operație uitată. */
public final class ServerWiring {

    private ServerWiring() {
    }

    /**
     * Toate handlerele, fără rapoarte: {@code GENERATE_REPORT} rămâne neînregistrat. Folosit în teste; serverul
     * real apelează varianta cu {@link ReportService}.
     *
     * @throws IllegalStateException dacă două handlere se înregistrează pe aceeași operație
     */
    public static void registerAll(CommandDispatcher dispatcher, AuthService auth, AuthorizationService authz,
                                   UserService users, NetworkService network, SimulationService simulation,
                                   ConflictSource conflicts) {
        AuthHandlers.register(dispatcher, auth, authz);
        UserHandlers.register(dispatcher, users);
        StationHandlers.register(dispatcher, network);
        TrainHandlers.register(dispatcher, network);
        ConsultationHandlers.register(dispatcher, network, simulation);
        ScheduleHandlers.register(dispatcher, simulation);
        DelayHandlers.register(dispatcher, simulation);
        ConflictHandlers.register(dispatcher, simulation, conflicts);
        SimulationHandlers.register(dispatcher, network, simulation);
    }

    /**
     * Toate handlerele, inclusiv {@code GENERATE_REPORT}.
     *
     * @throws IllegalStateException dacă două handlere se înregistrează pe aceeași operație
     */
    public static void registerAll(CommandDispatcher dispatcher, AuthService auth, AuthorizationService authz,
                                   UserService users, NetworkService network, SimulationService simulation,
                                   ConflictSource conflicts, ReportService reports) {
        registerAll(dispatcher, auth, authz, users, network, simulation, conflicts);
        ReportHandlers.register(dispatcher, reports);
    }
}