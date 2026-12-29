package ro.rail.server;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.time.Clock;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.Test;
import ro.rail.common.model.DayTime;
import ro.rail.common.protocol.Operation;
import ro.rail.server.auth.AuthService;
import ro.rail.server.auth.AuthorizationService;
import ro.rail.server.auth.InMemoryUserDao;
import ro.rail.server.auth.PasswordHasher;
import ro.rail.server.auth.SessionManager;
import ro.rail.server.auth.UserService;
import ro.rail.server.command.CommandDispatcher;
import ro.rail.server.report.MarkdownReportGenerator;
import ro.rail.server.report.PdfReportGenerator;
import ro.rail.server.report.ReportDataService;
import ro.rail.server.report.ReportService;
import ro.rail.server.service.DaySnapshot;
import ro.rail.server.service.InMemoryStationDao;
import ro.rail.server.service.InMemoryTrainDao;
import ro.rail.server.service.ManualSimulationClock;
import ro.rail.server.service.NetworkService;
import ro.rail.server.service.RunStore;
import ro.rail.server.service.SimulationService;

/** Cu serviciul de rapoarte, toate operațiile protocolului au handler. */
class ServerWiringReportsTest {

    private static CommandDispatcher wired() {
        InMemoryUserDao users = new InMemoryUserDao();
        SessionManager sessions = new SessionManager();
        PasswordHasher hasher = new PasswordHasher(1000);
        AuthorizationService authz = new AuthorizationService();
        AuthService auth = new AuthService(InMemoryUserDao.transactor(), users, hasher, sessions);
        UserService userService = new UserService(InMemoryUserDao.transactor(), users, hasher, sessions);
        NetworkService network = new NetworkService(InMemoryUserDao.transactor(), new InMemoryStationDao(),
                new InMemoryTrainDao());
        SimulationService simulation = new SimulationService(new RunStore() {
            @Override
            public DaySnapshot loadCurrentDay() {
                return new DaySnapshot(LocalDate.of(2026, 12, 29), List.of());
            }

            @Override
            public DaySnapshot advanceDay() {
                return loadCurrentDay();
            }
        }, new ManualSimulationClock(DayTime.of(0, 0)));
        ReportService reports = new ReportService(
                new ReportDataService(period -> {
                    throw new IllegalStateException("nu se folosește în acest test");
                }),
                List.of(new MarkdownReportGenerator(), new PdfReportGenerator()), Path.of("reports"), Clock.systemUTC());
        CommandDispatcher dispatcher = new CommandDispatcher(sessions, authz);
        ServerWiring.registerAll(dispatcher, auth, authz, userService, network, simulation, date -> List.of(),
                reports);
        return dispatcher;
    }

    @Test
    void everyOperationHasAHandlerWhenTheReportServiceIsGiven() {
        CommandDispatcher dispatcher = wired();

        assertTrue(dispatcher.unregisteredOperations().isEmpty(),
                "operații fără handler: " + dispatcher.unregisteredOperations());
        assertTrue(dispatcher.isRegistered(Operation.GENERATE_REPORT));
    }
}