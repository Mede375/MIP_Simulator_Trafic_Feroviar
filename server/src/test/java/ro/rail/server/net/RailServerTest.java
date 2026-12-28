package ro.rail.server.net;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonObject;
import java.io.IOException;
import java.net.InetAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import ro.rail.common.protocol.ErrorCode;
import ro.rail.common.protocol.MessageIO;
import ro.rail.common.protocol.Operation;
import ro.rail.common.protocol.Request;
import ro.rail.common.protocol.Response;

class RailServerTest {

    /** Procesor de test: răspunde cu OK, reține deconectările și permite scenarii speciale. */
    private static final class TestProcessor implements RequestProcessor {
        final ConcurrentLinkedQueue<String> disconnectedTokens = new ConcurrentLinkedQueue<>();
        final CountDownLatch rendezvous = new CountDownLatch(2);
        volatile boolean failOnDelay;
        volatile boolean wrongId;

        @Override
        public Response process(Request request, ClientConnection connection) {
            if (request.op() == Operation.LOGIN) {
                connection.setAttribute("token", "tok-" + connection.id());
                JsonObject data = new JsonObject();
                data.addProperty("token", "tok-" + connection.id());
                return Response.ok(request.id(), data);
            }
            if (request.op() == Operation.LIST_STATIONS) {
                // ambii clienți trebuie să fie serviți în același timp ca să treacă de bariera asta
                rendezvous.countDown();
                try {
                    if (!rendezvous.await(5, TimeUnit.SECONDS)) {
                        return Response.error(request.id(), ErrorCode.INTERNAL_ERROR, "nu au fost serviți simultan");
                    }
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                return Response.ok(request.id(), null);
            }
            if (request.op() == Operation.ADD_DELAY && failOnDelay) {
                throw new IllegalStateException("bug intenționat");
            }
            if (wrongId) {
                return Response.ok(request.id() + 1000, null);
            }
            return Response.ok(request.id(), null);
        }

        @Override
        public void onDisconnect(ClientConnection connection) {
            Object token = connection.attribute("token");
            disconnectedTokens.add(token == null ? "anonim-" + connection.id() : token.toString());
        }
    }

    private static final class Client implements AutoCloseable {
        final Socket socket;
        final MessageIO io;

        Client(int port) throws IOException {
            socket = new Socket(InetAddress.getLoopbackAddress(), port);
            socket.setSoTimeout(5000);
            io = new MessageIO(socket.getInputStream(), socket.getOutputStream());
        }

        Response call(long id, Operation op) throws IOException {
            io.send(new Request(id, op, null, null));
            return io.receiveResponse();
        }

        void sendRaw(String text) throws IOException {
            socket.getOutputStream().write(text.getBytes(StandardCharsets.UTF_8));
            socket.getOutputStream().flush();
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

    private TestProcessor processor;
    private RailServer server;
    private final List<Client> clients = new ArrayList<>();

    @BeforeEach
    void startServer() throws IOException {
        processor = new TestProcessor();
        server = new RailServer(0, 64, 0, processor);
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
    void startAssignsAFreePortAndAnswersARequestWithTheSameId() throws Exception {
        assertTrue(server.port() > 0);
        assertTrue(server.isRunning());

        Client c = connect();
        Response r = c.call(41, Operation.LOGOUT);

        assertTrue(r.isOk());
        assertEquals(41, r.id());
    }

    @Test
    void severalRequestsOnTheSameConnectionAreAnsweredInOrder() throws Exception {
        Client c = connect();

        for (long id = 1; id <= 5; id++) {
            assertEquals(id, c.call(id, Operation.LOGOUT).id());
        }
    }

    @Test
    void twoClientsAreServedAtTheSameTime() throws Exception {
        Client a = connect();
        Client b = connect();
        a.io.send(new Request(1, Operation.LIST_STATIONS, null, null));
        b.io.send(new Request(2, Operation.LIST_STATIONS, null, null));

        Response ra = a.io.receiveResponse();
        Response rb = b.io.receiveResponse();

        assertTrue(ra.isOk(), String.valueOf(ra.message()));
        assertTrue(rb.isOk(), String.valueOf(rb.message()));
        assertEquals(1, ra.id());
        assertEquals(2, rb.id());
    }

    @Test
    void manyClientsRunInterleavedRequests() throws Exception {
        int n = 20;
        List<Client> cs = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            cs.add(connect());
        }
        assertTrue(waitFor(() -> server.activeConnections() == n));

        for (int round = 1; round <= 5; round++) {
            for (int i = 0; i < n; i++) {
                cs.get(i).io.send(new Request(round * 1000L + i, Operation.LOGOUT, null, null));
            }
            for (int i = 0; i < n; i++) {
                assertEquals(round * 1000L + i, cs.get(i).io.receiveResponse().id());
            }
        }
    }

    @Test
    void disconnectingOneClientDoesNotAffectTheOthers() throws Exception {
        Client a = connect();
        Client b = connect();
        a.call(1, Operation.LOGIN);
        b.call(2, Operation.LOGIN);
        assertTrue(waitFor(() -> server.activeConnections() == 2));

        a.close();

        assertTrue(waitFor(() -> server.activeConnections() == 1));
        assertEquals(1, processor.disconnectedTokens.size());
        assertTrue(b.call(3, Operation.LOGOUT).isOk());
        assertEquals(1, processor.disconnectedTokens.size());
    }

    @Test
    void abruptCloseGivesTheProcessorTheConnectionStateToInvalidateTheSession() throws Exception {
        Client a = connect();
        Response login = a.call(1, Operation.LOGIN);
        String token = login.data().get("token").getAsString();

        a.close();

        assertTrue(waitFor(() -> processor.disconnectedTokens.contains(token)));
    }

    @Test
    void invalidJsonGetsBadRequestAndTheConnectionStaysOpen() throws Exception {
        Client c = connect();

        c.sendRaw("asta nu este json\n");
        Response bad = c.io.receiveResponse();

        assertFalse(bad.isOk());
        assertEquals(ErrorCode.BAD_REQUEST, bad.code());
        assertTrue(c.call(7, Operation.LOGOUT).isOk());
    }

    @Test
    void unknownOperationGetsBadRequestWithTheRequestId() throws Exception {
        Client c = connect();

        c.sendRaw("{\"id\":12,\"op\":\"FLY_TRAIN\"}\n");
        Response bad = c.io.receiveResponse();

        assertEquals(ErrorCode.BAD_REQUEST, bad.code());
        assertEquals(12, bad.id());
        assertTrue(c.call(13, Operation.LOGOUT).isOk());
    }

    @Test
    void lineOverTheLimitClosesTheConnection() throws Exception {
        Client c = connect();
        c.call(1, Operation.LOGIN);

        c.sendRaw("x".repeat(MessageIO.DEFAULT_MAX_LINE_BYTES + 10) + "\n");

        // clientul fie primește BAD_REQUEST și apoi sfârșitul fluxului, fie conexiunea cade direct
        try {
            Response r = c.io.receiveResponse();
            if (r != null) {
                assertEquals(ErrorCode.BAD_REQUEST, r.code());
                assertNull(c.io.receiveResponse());
            }
        } catch (IOException connectionReset) {
            // acceptabil: serverul a închis conexiunea cu date necitite
        }
        assertTrue(waitFor(() -> server.activeConnections() == 0));
        assertEquals(1, processor.disconnectedTokens.size());
    }

    @Test
    void unexpectedExceptionBecomesInternalErrorAndTheConnectionStaysOpen() throws Exception {
        processor.failOnDelay = true;
        Client c = connect();

        Response r = c.call(5, Operation.ADD_DELAY);

        assertEquals(ErrorCode.INTERNAL_ERROR, r.code());
        assertEquals(5, r.id());
        assertFalse(r.message().contains("bug intenționat"));
        assertTrue(c.call(6, Operation.LOGOUT).isOk());
    }

    @Test
    void theResponseAlwaysCarriesTheRequestId() throws Exception {
        processor.wrongId = true;
        Client c = connect();

        assertEquals(9, c.call(9, Operation.LOGOUT).id());
    }

    @Test
    void stoppingTheServerClosesEveryConnectionAndNotifiesTheProcessor() throws Exception {
        Client a = connect();
        Client b = connect();
        a.call(1, Operation.LOGIN);
        b.call(2, Operation.LOGIN);

        server.stop();

        assertFalse(server.isRunning());
        assertEquals(2, processor.disconnectedTokens.size());
        assertEquals(0, server.activeConnections());
        try {
            assertNull(a.io.receiveResponse());
        } catch (IOException closed) {
            // acceptabil
        }
    }

    @Test
    void stopCanBeCalledTwice() {
        server.stop();
        server.stop();
        assertFalse(server.isRunning());
    }

    @Test
    void serverRejectsClientsOverTheLimitWithAnErrorResponse() throws Exception {
        server.stop();
        server = new RailServer(0, 1, 0, processor);
        server.start();
        Client first = connect();
        assertTrue(first.call(1, Operation.LOGOUT).isOk());

        Client second = connect();
        Response r = second.io.receiveResponse();

        assertNotNull(r);
        assertFalse(r.isOk());
        assertEquals(ErrorCode.INTERNAL_ERROR, r.code());
        assertTrue(first.call(2, Operation.LOGOUT).isOk());
    }

    @Test
    void idleClientsAreDisconnectedAfterTheTimeout() throws Exception {
        server.stop();
        server = new RailServer(0, 8, 200, processor);
        server.start();
        Client c = connect();
        c.call(1, Operation.LOGIN);

        assertTrue(waitFor(() -> server.activeConnections() == 0));
        assertEquals(1, processor.disconnectedTokens.size());
    }

    @Test
    void startingTwiceIsRefused() {
        boolean refused = false;
        try {
            server.start();
        } catch (IllegalStateException e) {
            refused = true;
        } catch (IOException e) {
            // nu ar trebui
        }
        assertTrue(refused);
    }
}