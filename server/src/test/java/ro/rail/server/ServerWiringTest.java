package ro.rail.server;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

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
import ro.rail.server.service.DaySnapshot;
import ro.rail.server.service.InMemoryStationDao;
import ro.rail.server.service.InMemoryTrainDao;
import ro.rail.server.service.ManualSimulationClock;
import ro.rail.server.service.NetworkService;
import ro.rail.server.service.RunStore;
import ro.rail.server.service.SimulationService;

/** Toate handlerele se înregistrează fără dubluri și acoperă protocolul (cu excepția rapoartelor, încă nefăcute). */
class ServerWiringTest {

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
        CommandDispatcher dispatcher = new CommandDispatcher(sessions, authz);
        ServerWiring.registerAll(dispatcher, auth, authz, userService, network, simulation, date -> List.of());
        return dispatcher;
    }

    @Test
    void everyOperationExceptReportsHasAHandler() {
        List<Operation> missing = wired().unregisteredOperations();

        assertTrue(missing.stream().allMatch(op -> op == Operation.GENERATE_REPORT),
                "operații fără handler: " + missing);
    }

    @Test
    void theMainOperationsAreRegistered() {
        CommandDispatcher d = wired();

        for (Operation op : List.of(Operation.LOGIN, Operation.LOGOUT, Operation.LIST_STATIONS,
                Operation.CREATE_STATION, Operation.LIST_TRAINS, Operation.GET_ROUTE, Operation.CREATE_TRAIN,
                Operation.LIST_USERS, Operation.UPDATE_USER, Operation.GET_SCHEDULE, Operation.ADD_DELAY,
                Operation.LIST_CONFLICTS, Operation.GET_OCCUPANCY, Operation.ADVANCE_DAY)) {
            assertTrue(d.isRegistered(op), op + " nu are handler");
        }
    }

    @Test
    void registeringTwiceIsRejectedSoADuplicateCannotHide() {
        CommandDispatcher d = wired();

        assertThrows(IllegalStateException.class, () -> d.register(Operation.LIST_TRAINS, (r, c) -> null));
        assertDoesNotThrow(() -> assertEquals(1, d.unregisteredOperations().size()));
    }
}