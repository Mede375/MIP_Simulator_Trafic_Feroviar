package ro.rail.server.command;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonObject;
import java.net.InetAddress;
import java.net.Socket;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import ro.rail.common.model.DayOverflowException;
import ro.rail.common.protocol.ErrorCode;
import ro.rail.common.protocol.MessageIO;
import ro.rail.common.protocol.Operation;
import ro.rail.common.protocol.Request;
import ro.rail.common.protocol.Response;
import ro.rail.server.db.DatabaseException;
import ro.rail.server.net.ClientConnection;
import ro.rail.server.net.RailServer;

class CommandDispatcherTest {

    /** Sesiuni în memorie: LOGIN-ul de test creează tokenuri, iar testele pot verifica invalidarea. */
    private static final class FakeSessions implements SessionValidator {
        final Set<String> active = ConcurrentHashMap.newKeySet();
        final List<String> invalidated = new CopyOnWriteArrayList<>();
        boolean failOnInvalidate;

        @Override
        public boolean isValid(String token) {
            return active.contains(token);
        }

        @Override
        public void invalidate(String token) {
            if (failOnInvalidate) {
                throw new IllegalStateException("eroare la invalidare");
            }
            invalidated.add(token);
            active.remove(token);
        }
    }

    private FakeSessions sessions;
    private CommandDispatcher dispatcher;
    private ClientConnection connection;

    @BeforeEach
    void setUp() {
        sessions = new FakeSessions();
        sessions.active.add("tok");
        dispatcher = new CommandDispatcher(sessions);
        connection = new ClientConnection(1, "127.0.0.1:1000");
    }

    private static Request request(long id, Operation op, String token) {
        return new Request(id, op, token, null);
    }

    private Response call(Operation op, String token) {
        return dispatcher.process(request(5, op, token), connection);
    }

    @Test
    void loginNeedsNoToken() {
        dispatcher.register(Operation.LOGIN, (r, c) -> {
            JsonObject data = new JsonObject();
            data.addProperty("token", "abc");
            return data;
        });

        Response r = call(Operation.LOGIN, null);

        assertTrue(r.isOk());
        assertEquals(5, r.id());
        assertEquals("abc", r.data().get("token").getAsString());
    }

    @Test
    void otherOperationsWithoutAValidTokenAreAuthRequiredAndTheHandlerDoesNotRun() {
        AtomicInteger calls = new AtomicInteger();
        dispatcher.register(Operation.LIST_STATIONS, (r, c) -> {
            calls.incrementAndGet();
            return null;
        });

        for (String token : new String[] {null, "", "   ", "necunoscut"}) {
            Response r = call(Operation.LIST_STATIONS, token);
            assertEquals(ErrorCode.AUTH_REQUIRED, r.code(), "token: " + token);
            assertEquals(5, r.id());
        }
        assertEquals(0, calls.get());
    }

    @Test
    void authIsCheckedBeforeLookingForAHandler() {
        Response r = call(Operation.DELETE_TRAIN, null);

        assertEquals(ErrorCode.AUTH_REQUIRED, r.code());
    }

    @Test
    void validTokenRunsTheHandlerWithTheRequestAndTheConnection() {
        JsonObject params = new JsonObject();
        params.addProperty("id", "BRV");
        dispatcher.register(Operation.GET_STATION, (r, c) -> {
            assertSame(connection, c);
            JsonObject data = new JsonObject();
            data.addProperty("station", r.params().get("id").getAsString());
            return data;
        });

        Response r = dispatcher.process(new Request(9, Operation.GET_STATION, "tok", params), connection);

        assertTrue(r.isOk());
        assertEquals(9, r.id());
        assertEquals("BRV", r.data().get("station").getAsString());
    }

    @Test
    void handlerReturningNullGivesAnEmptyOkResponse() {
        dispatcher.register(Operation.LOGOUT, (r, c) -> null);

        Response r = call(Operation.LOGOUT, "tok");

        assertTrue(r.isOk());
        assertTrue(r.data().isEmpty());
    }

    @Test
    void commandExceptionKeepsItsCodeAndMessage() {
        dispatcher.register(Operation.GET_STATION, (r, c) -> {
            throw CommandException.notFound("Gara BRV nu există");
        });
        dispatcher.register(Operation.DELETE_STATION, (r, c) -> {
            throw CommandException.forbidden("Doar administratorul poate șterge");
        });
        dispatcher.register(Operation.CREATE_STATION, (r, c) -> {
            throw CommandException.validation("Numele lipsește");
        });

        Response notFound = call(Operation.GET_STATION, "tok");
        assertEquals(ErrorCode.NOT_FOUND, notFound.code());
        assertEquals("Gara BRV nu există", notFound.message());
        assertEquals(ErrorCode.FORBIDDEN, call(Operation.DELETE_STATION, "tok").code());
        assertEquals(ErrorCode.VALIDATION, call(Operation.CREATE_STATION, "tok").code());
    }

    @Test
    void domainAndDatabaseExceptionsMapToProtocolCodes() {
        dispatcher.register(Operation.ADD_DELAY, (r, c) -> {
            throw new DayOverflowException("Sosirea ar depăși 23:59");
        });
        dispatcher.register(Operation.UPDATE_TRAIN, (r, c) -> {
            throw new IllegalArgumentException("Platforme invalide");
        });
        dispatcher.register(Operation.LIST_TRAINS, (r, c) -> {
            throw new DatabaseException("SQLITE_BUSY la tabela train");
        });

        Response overflow = call(Operation.ADD_DELAY, "tok");
        assertEquals(ErrorCode.DAY_OVERFLOW, overflow.code());
        assertEquals("Sosirea ar depăși 23:59", overflow.message());

        Response validation = call(Operation.UPDATE_TRAIN, "tok");
        assertEquals(ErrorCode.VALIDATION, validation.code());
        assertEquals("Platforme invalide", validation.message());

        Response db = call(Operation.LIST_TRAINS, "tok");
        assertEquals(ErrorCode.DB_ERROR, db.code());
        assertFalse(db.message().contains("SQLITE"), "detaliile interne nu ajung la client");
    }

    @Test
    void unexpectedExceptionsBecomeInternalErrorWithoutDetails() {
        dispatcher.register(Operation.LIST_USERS, (r, c) -> {
            throw new NullPointerException("câmp intern lipsă");
        });
        dispatcher.register(Operation.GET_OCCUPANCY, (r, c) -> {
            throw new Exception("excepție verificată");
        });

        Response npe = call(Operation.LIST_USERS, "tok");
        assertEquals(ErrorCode.INTERNAL_ERROR, npe.code());
        assertFalse(npe.message().contains("intern lipsă"));
        assertEquals(ErrorCode.INTERNAL_ERROR, call(Operation.GET_OCCUPANCY, "tok").code());
    }

    @Test
    void operationWithoutAHandlerIsInternalErrorForAnAuthenticatedUser() {
        Response r = call(Operation.GENERATE_REPORT, "tok");

        assertEquals(ErrorCode.INTERNAL_ERROR, r.code());
        assertTrue(r.message().contains("GENERATE_REPORT"));
    }

    @Test
    void unregisteredOperationsListsWhatIsMissingUntilEverythingIsRegistered() {
        assertEquals(Operation.values().length, dispatcher.unregisteredOperations().size());

        dispatcher.register(Operation.LOGIN, (r, c) -> null);
        assertTrue(dispatcher.isRegistered(Operation.LOGIN));
        assertFalse(dispatcher.unregisteredOperations().contains(Operation.LOGIN));
        assertEquals(Operation.LOGOUT, dispatcher.unregisteredOperations().get(0));

        for (Operation op : Operation.values()) {
            if (!dispatcher.isRegistered(op)) {
                dispatcher.register(op, (r, c) -> null);
            }
        }
        assertTrue(dispatcher.unregisteredOperations().isEmpty());
    }

    @Test
    void registeringTheSameOperationTwiceIsRefused() {
        dispatcher.register(Operation.LOGIN, (r, c) -> null);

        assertThrows(IllegalStateException.class, () -> dispatcher.register(Operation.LOGIN, (r, c) -> null));
    }

    @Test
    void disconnectInvalidatesTheSessionOfTheConnectionExactlyOnce() {
        connection.setAttribute(CommandDispatcher.TOKEN_ATTRIBUTE, "tok");

        dispatcher.onDisconnect(connection);
        dispatcher.onDisconnect(connection);

        assertEquals(List.of("tok"), sessions.invalidated);
        assertNull(connection.attribute(CommandDispatcher.TOKEN_ATTRIBUTE));
        assertEquals(ErrorCode.AUTH_REQUIRED, call(Operation.LIST_STATIONS, "tok").code());
    }

    @Test
    void disconnectWithoutALoginDoesNothing() {
        dispatcher.onDisconnect(connection);

        assertTrue(sessions.invalidated.isEmpty());
    }

    @Test
    void failureWhileInvalidatingDoesNotPropagate() {
        sessions.failOnInvalidate = true;
        connection.setAttribute(CommandDispatcher.TOKEN_ATTRIBUTE, "tok");

        dispatcher.onDisconnect(connection);

        assertNull(connection.attribute(CommandDispatcher.TOKEN_ATTRIBUTE));
    }

    @Test
    void worksOverARealSocketWithLoginThenAProtectedOperationThenDisconnect() throws Exception {
        dispatcher.register(Operation.LOGIN, (r, c) -> {
            sessions.active.add("sesiune-1");
            c.setAttribute(CommandDispatcher.TOKEN_ATTRIBUTE, "sesiune-1");
            JsonObject data = new JsonObject();
            data.addProperty("token", "sesiune-1");
            return data;
        });
        dispatcher.register(Operation.LIST_STATIONS, (r, c) -> {
            JsonObject data = new JsonObject();
            data.addProperty("count", 4);
            return data;
        });
        dispatcher.register(Operation.ADD_DELAY, (r, c) -> {
            throw new DayOverflowException("peste 23:59");
        });

        try (RailServer server = new RailServer(0, 8, 0, dispatcher)) {
            server.start();
            try (Socket socket = new Socket(InetAddress.getLoopbackAddress(), server.port())) {
                socket.setSoTimeout(5000);
                MessageIO io = new MessageIO(socket.getInputStream(), socket.getOutputStream());

                io.send(request(1, Operation.LIST_STATIONS, null));
                assertEquals(ErrorCode.AUTH_REQUIRED, io.receiveResponse().code());

                io.send(request(2, Operation.LOGIN, null));
                Response login = io.receiveResponse();
                assertTrue(login.isOk());
                String token = login.data().get("token").getAsString();

                io.send(request(3, Operation.LIST_STATIONS, token));
                Response list = io.receiveResponse();
                assertEquals(3, list.id());
                assertEquals(4, list.data().get("count").getAsInt());

                io.send(request(4, Operation.ADD_DELAY, token));
                assertEquals(ErrorCode.DAY_OVERFLOW, io.receiveResponse().code());

                io.send(request(5, Operation.GENERATE_REPORT, token));
                assertEquals(ErrorCode.INTERNAL_ERROR, io.receiveResponse().code());
            }
            waitUntilInvalidated();
        }
        assertEquals(List.of("sesiune-1"), sessions.invalidated);
    }

    private void waitUntilInvalidated() throws InterruptedException {
        long end = System.currentTimeMillis() + 5000;
        while (System.currentTimeMillis() < end) {
            if (!sessions.invalidated.isEmpty()) {
                return;
            }
            Thread.sleep(10);
        }
    }
}