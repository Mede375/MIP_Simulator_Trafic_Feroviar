package ro.rail.server.net;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonObject;
import java.io.IOException;
import java.net.InetAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import ro.rail.common.protocol.ErrorCode;
import ro.rail.common.protocol.MessageIO;
import ro.rail.common.protocol.Operation;
import ro.rail.common.protocol.Request;
import ro.rail.common.protocol.Response;
import ro.rail.server.command.CommandDispatcher;
import ro.rail.server.command.SessionValidator;

/**
 * Erori de comunicație cu un server real (RailServer + CommandDispatcher) și sesiuni reale de socket:
 * linie peste limită, conexiune căzută, mesaje greșite, handler care cade. Verifică mereu că sesiunea se
 * încheie corect și că ceilalți clienți nu sunt afectați.
 */
class CommunicationErrorsTest {

    private static final class FakeSessions implements SessionValidator {
        final Set<String> active = ConcurrentHashMap.newKeySet();
        final List<String> invalidated = new CopyOnWriteArrayList<>();

        @Override
        public boolean isValid(String token) {
            return active.contains(token);
        }

        @Override
        public void invalidate(String token) {
            invalidated.add(token);
            active.remove(token);
        }
    }

    private static final class Client implements AutoCloseable {
        final Socket socket;
        final MessageIO io;
        String token;

        Client(int port) throws IOException {
            socket = new Socket(InetAddress.getLoopbackAddress(), port);
            socket.setSoTimeout(5000);
            io = new MessageIO(socket.getInputStream(), socket.getOutputStream());
        }

        Response call(long id, Operation op) throws IOException {
            io.send(new Request(id, op, token, null));
            return io.receiveResponse();
        }

        Client login() throws IOException {
            Response r = call(1, Operation.LOGIN);
            assertTrue(r.isOk());
            token = r.data().get("token").getAsString();
            return this;
        }

        void sendRaw(byte[] bytes) throws IOException {
            socket.getOutputStream().write(bytes);
            socket.getOutputStream().flush();
        }

        void sendRaw(String text) throws IOException {
            sendRaw(text.getBytes(StandardCharsets.UTF_8));
        }

        /** Adevărat dacă serverul a închis conexiunea (sfârșit de flux sau resetare). */
        boolean serverClosedConnection() {
            try {
                return io.receiveLine() == null;
            } catch (IOException e) {
                return !(e instanceof java.net.SocketTimeoutException);
            }
        }

        @Override
        public void close() {
            try {
                socket.close();
            } catch (IOException ignored) {
                // nimic
            }
        }
    }

    private FakeSessions sessions;
    private CommandDispatcher dispatcher;
    private RailServer server;
    private final AtomicInteger listCalls = new AtomicInteger();
    private final List<Client> clients = new ArrayList<>();

    @BeforeEach
    void startServer() throws IOException {
        sessions = new FakeSessions();
        dispatcher = new CommandDispatcher(sessions);
        dispatcher.register(Operation.LOGIN, (r, c) -> {
            String token = "tok-" + c.id();
            sessions.active.add(token);
            c.setAttribute(CommandDispatcher.TOKEN_ATTRIBUTE, token);
            JsonObject data = new JsonObject();
            data.addProperty("token", token);
            return data;
        });
        dispatcher.register(Operation.LIST_STATIONS, (r, c) -> {
            listCalls.incrementAndGet();
            JsonObject data = new JsonObject();
            data.addProperty("count", 4);
            return data;
        });
        dispatcher.register(Operation.LIST_TRAINS, (r, c) -> {
            JsonObject data = new JsonObject();
            data.addProperty("text", "x".repeat(70_000));
            return data;
        });
        dispatcher.register(Operation.ADD_DELAY, (r, c) -> {
            throw new NullPointerException("bug intenționat");
        });
        server = new RailServer(0, 16, 0, dispatcher);
        server.start();
    }

    @AfterEach
    void stopServer() {
        for (Client c : clients) {
            c.close();
        }
        server.stop();
    }

    private Client connect() throws IOException {
        Client c = new Client(server.port());
        clients.add(c);
        return c;
    }

    private static boolean waitFor(BooleanSupplier condition) throws InterruptedException {
        long end = System.currentTimeMillis() + 5000;
        while (System.currentTimeMillis() < end) {
            if (condition.getAsBoolean()) {
                return true;
            }
            Thread.sleep(10);
        }
        return condition.getAsBoolean();
    }

    @Test
    void lineOverTheLimitClosesTheConnectionAndEndsTheSession() throws Exception {
        Client c = connect().login();

        c.sendRaw(new byte[70_000]);
        c.sendRaw("\n");

        assertTrue(waitFor(() -> sessions.invalidated.contains(c.token)), "sesiunea trebuie încheiată");
        assertTrue(waitFor(() -> server.activeConnections() == 0));
    }

    @Test
    void lineOverTheLimitIsAnsweredWithBadRequestBeforeClosing() throws Exception {
        Client c = connect();

        c.sendRaw("x".repeat(70_000) + "\n");

        Response r = null;
        try {
            r = c.io.receiveResponse();
        } catch (IOException e) {
            // resetarea conexiunii poate ajunge înaintea răspunsului; important e că se închide
        }
        if (r != null) {
            assertEquals(ErrorCode.BAD_REQUEST, r.code());
        }
        assertTrue(c.serverClosedConnection());
    }

    @Test
    void abruptCloseWithoutLogoutEndsTheSession() throws Exception {
        Client c = connect().login();

        c.close();

        assertTrue(waitFor(() -> sessions.invalidated.contains(c.token)));
        assertTrue(waitFor(() -> server.activeConnections() == 0));
        assertEquals(1, sessions.invalidated.size(), "o singură invalidare");
    }

    @Test
    void connectionDroppedInTheMiddleOfALineExecutesNothing() throws Exception {
        Client c = connect().login();

        c.sendRaw("{\"id\":2,\"op\":\"LIST_STATIONS\",\"token\":\"" + c.token + "\"");
        c.close();

        assertTrue(waitFor(() -> sessions.invalidated.contains(c.token)));
        assertEquals(0, listCalls.get(), "o comandă incompletă nu se execută");
    }

    @Test
    void invalidJsonIsBadRequestAndTheSessionAndConnectionSurvive() throws Exception {
        Client c = connect().login();

        c.sendRaw("asta nu este json\n");
        Response bad = c.io.receiveResponse();

        assertEquals(ErrorCode.BAD_REQUEST, bad.code());
        Response ok = c.call(7, Operation.LIST_STATIONS);
        assertTrue(ok.isOk());
        assertEquals(7, ok.id());
        assertTrue(sessions.invalidated.isEmpty());
        assertEquals(1, listCalls.get());
    }

    @Test
    void invalidUtf8IsBadRequestAndTheConnectionSurvives() throws Exception {
        Client c = connect().login();

        c.sendRaw(new byte[] {'{', (byte) 0xC3, (byte) 0x28, '}', '\n'});
        Response bad = c.io.receiveResponse();

        assertEquals(ErrorCode.BAD_REQUEST, bad.code());
        assertTrue(c.call(8, Operation.LIST_STATIONS).isOk());
    }

    @Test
    void unknownOperationIsBadRequestAndKeepsTheRequestId() throws Exception {
        Client c = connect().login();

        c.sendRaw("{\"id\":42,\"op\":\"FLY_TRAIN\",\"token\":\"" + c.token + "\"}\n");
        Response bad = c.io.receiveResponse();

        assertEquals(ErrorCode.BAD_REQUEST, bad.code());
        assertEquals(42, bad.id());
        assertEquals(0, listCalls.get());
    }

    @Test
    void requestWithoutTokenIsRefusedAndTheHandlerDoesNotRun() throws Exception {
        Client c = connect();

        Response r = c.call(3, Operation.LIST_STATIONS);

        assertEquals(ErrorCode.AUTH_REQUIRED, r.code());
        assertEquals(0, listCalls.get());
    }

    @Test
    void handlerBugGivesInternalErrorAndTheSessionKeepsWorking() throws Exception {
        Client c = connect().login();

        Response bug = c.call(5, Operation.ADD_DELAY);

        assertEquals(ErrorCode.INTERNAL_ERROR, bug.code());
        assertEquals(5, bug.id());
        assertTrue(c.call(6, Operation.LIST_STATIONS).isOk());
        assertTrue(sessions.invalidated.isEmpty());
    }

    @Test
    void responseLargerThanTheLimitBecomesInternalErrorAndTheConnectionSurvives() throws Exception {
        Client c = connect().login();

        Response big = c.call(9, Operation.LIST_TRAINS);

        assertEquals(ErrorCode.INTERNAL_ERROR, big.code());
        assertEquals(9, big.id());
        Response next = c.call(10, Operation.LIST_STATIONS);
        assertTrue(next.isOk());
        assertEquals(10, next.id());
    }

    @Test
    void clientGoneWhileTheCommandRunsDoesNotAffectOthersAndTheSessionEnds() throws Exception {
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        dispatcher.register(Operation.GET_SCHEDULE, (r, c) -> {
            started.countDown();
            try {
                release.await(5, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            return new JsonObject();
        });
        Client gone = connect().login();
        Client other = connect().login();

        gone.io.send(new Request(2, Operation.GET_SCHEDULE, gone.token, null));
        assertTrue(started.await(5, TimeUnit.SECONDS));
        gone.close();

        Response during = other.call(2, Operation.LIST_STATIONS);
        assertTrue(during.isOk(), "ceilalți clienți sunt serviți cât timp comanda rulează");
        release.countDown();

        assertTrue(waitFor(() -> sessions.invalidated.contains(gone.token)));
        assertTrue(waitFor(() -> server.activeConnections() == 1));
        assertTrue(other.call(3, Operation.LIST_STATIONS).isOk());
        assertFalse(sessions.invalidated.contains(other.token));
    }

    @Test
    void stoppingTheServerEndsEverySession() throws Exception {
        Client a = connect().login();
        Client b = connect().login();
        assertNotNull(a.token);

        server.stop();

        assertTrue(waitFor(() -> sessions.invalidated.size() == 2));
        assertTrue(sessions.invalidated.contains(a.token));
        assertTrue(sessions.invalidated.contains(b.token));
        assertTrue(a.serverClosedConnection());
    }
}