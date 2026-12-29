package ro.rail.client.net;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonObject;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;
import ro.rail.common.protocol.ErrorCode;
import ro.rail.common.protocol.Operation;
import ro.rail.common.protocol.Response;

class ServerConnectionTest {

    private static ServerConnection connect(FakeServer server) throws ServerConnectionException {
        return ServerConnection.connect("127.0.0.1", server.port(), 2_000, 2_000);
    }

    private static JsonObject loginData() {
        JsonObject d = new JsonObject();
        d.addProperty("token", "tok-123");
        d.addProperty("username", "admin");
        d.addProperty("role", "ADMIN");
        return d;
    }

    private static JsonObject params(String key, String value) {
        JsonObject p = new JsonObject();
        p.addProperty(key, value);
        return p;
    }

    @Test
    void connectingToNothingFailsWithAClearMessage() throws Exception {
        int freePort;
        try (ServerSocket s = new ServerSocket(0)) {
            freePort = s.getLocalPort();
        }

        ServerConnectionException e = assertThrows(ServerConnectionException.class,
                () -> ServerConnection.connect("127.0.0.1", freePort, 1_000, 1_000));

        assertTrue(e.connectionLost());
        assertTrue(e.getMessage().contains(String.valueOf(freePort)), e.getMessage());
        assertTrue(e.getMessage().contains("Serverul rulează?"), e.getMessage());
    }

    @Test
    void anUnknownHostFailsWithAClearMessage() {
        ServerConnectionException e = assertThrows(ServerConnectionException.class,
                () -> ServerConnection.connect("gazda-care-nu-exista.invalid", 5000, 1_000, 1_000));

        assertTrue(e.getMessage().contains("gazda-care-nu-exista.invalid"), e.getMessage());
    }

    @Test
    void requestsAreSentWithGrowingIdsAndTheAnswerIsReturned() throws Exception {
        try (FakeServer server = new FakeServer(FakeServer.echo()); ServerConnection c = connect(server)) {
            Response first = c.send(Operation.LIST_STATIONS, null);
            Response second = c.send(Operation.GET_STATION, params("id", "BUC"));

            assertTrue(first.isOk());
            assertEquals("LIST_STATIONS", first.data().get("echo").getAsString());
            assertEquals(1, first.id());
            assertEquals(2, second.id());
            assertEquals("BUC", server.received().get(1).params().get("id").getAsString());
            assertTrue(c.isOpen());
        }
    }

    @Test
    void theTokenIsKeptAfterLoginAndSentWithEveryRequest() throws Exception {
        FakeServer.Behavior behavior = (request, io, socket) -> {
            io.send(Response.ok(request.id(), request.op() == Operation.LOGIN ? loginData() : new JsonObject()));
            return true;
        };
        try (FakeServer server = new FakeServer(behavior); ServerConnection c = connect(server)) {
            assertNull(c.token());
            assertFalse(c.isLoggedIn());

            c.send(Operation.LOGIN, params("username", "admin"));
            c.send(Operation.LIST_TRAINS, null);

            assertEquals("tok-123", c.token());
            assertTrue(c.isLoggedIn());
            assertEquals("admin", c.username());
            assertEquals("ADMIN", c.role());
            assertNull(server.received().get(0).token());
            assertEquals("tok-123", server.received().get(1).token());
        }
    }

    @Test
    void logoutForgetsTheSession() throws Exception {
        FakeServer.Behavior behavior = (request, io, socket) -> {
            io.send(Response.ok(request.id(), request.op() == Operation.LOGIN ? loginData() : new JsonObject()));
            return true;
        };
        try (FakeServer server = new FakeServer(behavior); ServerConnection c = connect(server)) {
            c.send(Operation.LOGIN, null);
            c.send(Operation.LOGOUT, null);
            c.send(Operation.LIST_TRAINS, null);

            assertNull(c.token());
            assertNull(c.username());
            assertNull(server.received().get(2).token());
        }
    }

    @Test
    void aFailedLoginDoesNotLogYouIn() throws Exception {
        FakeServer.Behavior behavior = (request, io, socket) -> {
            io.send(Response.error(request.id(), ErrorCode.AUTH_REQUIRED, "Utilizator sau parolă greșită"));
            return true;
        };
        try (FakeServer server = new FakeServer(behavior); ServerConnection c = connect(server)) {
            Response r = c.send(Operation.LOGIN, null);

            assertFalse(r.isOk());
            assertEquals(ErrorCode.AUTH_REQUIRED, r.code());
            assertNull(c.token());
            assertTrue(c.isOpen());
        }
    }

    @Test
    void aSessionThatTheServerNoLongerKnowsIsForgotten() throws Exception {
        FakeServer.Behavior behavior = (request, io, socket) -> {
            if (request.op() == Operation.LOGIN) {
                io.send(Response.ok(request.id(), loginData()));
            } else {
                io.send(Response.error(request.id(), ErrorCode.AUTH_REQUIRED, "Sesiune expirată"));
            }
            return true;
        };
        try (FakeServer server = new FakeServer(behavior); ServerConnection c = connect(server)) {
            c.send(Operation.LOGIN, null);
            assertTrue(c.isLoggedIn());

            Response r = c.send(Operation.LIST_STATIONS, null);

            assertEquals(ErrorCode.AUTH_REQUIRED, r.code());
            assertFalse(c.isLoggedIn());
            assertTrue(c.isOpen());
        }
    }

    @Test
    void errorAnswersAreReturnedNotThrown() throws Exception {
        FakeServer.Behavior behavior = (request, io, socket) -> {
            io.send(Response.error(request.id(), ErrorCode.VALIDATION, "Întârzierea trebuie să fie pozitivă"));
            return true;
        };
        try (FakeServer server = new FakeServer(behavior); ServerConnection c = connect(server)) {
            Response r = c.send(Operation.ADD_DELAY, null);
            Response again = c.send(Operation.ADD_DELAY, null);

            assertEquals(ErrorCode.VALIDATION, r.code());
            assertEquals("Întârzierea trebuie să fie pozitivă", r.message());
            assertEquals(ErrorCode.VALIDATION, again.code());
            assertTrue(c.isOpen());
        }
    }

    @Test
    void theServerClosingDuringARequestIsReportedAndTheConnectionIsClosed() throws Exception {
        FakeServer.Behavior behavior = (request, io, socket) -> false; // închide fără să răspundă
        try (FakeServer server = new FakeServer(behavior); ServerConnection c = connect(server)) {
            ServerConnectionException e = assertThrows(ServerConnectionException.class,
                    () -> c.send(Operation.LIST_STATIONS, null));

            assertTrue(e.connectionLost());
            assertTrue(e.getMessage().contains("închis"), e.getMessage());
            assertFalse(c.isOpen());
        }
    }

    @Test
    void afterALostConnectionNothingIsSentAndTheSessionIsGone() throws Exception {
        FakeServer.Behavior behavior = (request, io, socket) -> {
            if (request.op() == Operation.LOGIN) {
                io.send(Response.ok(request.id(), loginData()));
                return true;
            }
            return false;
        };
        try (FakeServer server = new FakeServer(behavior); ServerConnection c = connect(server)) {
            c.send(Operation.LOGIN, null);
            assertThrows(ServerConnectionException.class, () -> c.send(Operation.LIST_STATIONS, null));

            ServerConnectionException e = assertThrows(ServerConnectionException.class,
                    () -> c.send(Operation.LIST_STATIONS, null));

            assertTrue(e.connectionLost());
            assertEquals(2, server.received().size()); // a treia cerere nu a mai plecat
            assertNull(c.token());
        }
    }

    @Test
    void aServerThatStopsAnsweringIsGivenUpOn() throws Exception {
        FakeServer.Behavior silent = (request, io, socket) -> {
            Thread.sleep(2_000);
            return false;
        };
        try (FakeServer server = new FakeServer(silent);
             ServerConnection c = ServerConnection.connect("127.0.0.1", server.port(), 1_000, 200)) {
            ServerConnectionException e = assertThrows(ServerConnectionException.class,
                    () -> c.send(Operation.LIST_STATIONS, null));

            assertTrue(e.connectionLost());
            assertTrue(e.getMessage().contains("la timp"), e.getMessage());
            assertFalse(c.isOpen());
        }
    }

    @Test
    void anInvalidAnswerClosesTheConnection() throws Exception {
        FakeServer.Behavior behavior = (request, io, socket) -> {
            socket.getOutputStream().write("asta nu e json\n".getBytes(StandardCharsets.UTF_8));
            socket.getOutputStream().flush();
            return true;
        };
        try (FakeServer server = new FakeServer(behavior); ServerConnection c = connect(server)) {
            ServerConnectionException e = assertThrows(ServerConnectionException.class,
                    () -> c.send(Operation.LIST_STATIONS, null));

            assertTrue(e.connectionLost());
            assertTrue(e.getMessage().contains("invalid"), e.getMessage());
            assertFalse(c.isOpen());
        }
    }

    @Test
    void anAnswerForAnotherRequestClosesTheConnection() throws Exception {
        FakeServer.Behavior behavior = (request, io, socket) -> {
            io.send(Response.ok(request.id() + 5, new JsonObject()));
            return true;
        };
        try (FakeServer server = new FakeServer(behavior); ServerConnection c = connect(server)) {
            ServerConnectionException e = assertThrows(ServerConnectionException.class,
                    () -> c.send(Operation.LIST_STATIONS, null));

            assertTrue(e.connectionLost());
            assertFalse(c.isOpen());
        }
    }

    @Test
    void aRequestThatIsTooBigIsRefusedLocallyAndTheConnectionStaysUsable() throws Exception {
        try (FakeServer server = new FakeServer(FakeServer.echo()); ServerConnection c = connect(server)) {
            JsonObject big = params("text", "x".repeat(70_000));

            ServerConnectionException e = assertThrows(ServerConnectionException.class,
                    () -> c.send(Operation.CREATE_STATION, big));

            assertFalse(e.connectionLost());
            assertTrue(c.isOpen());
            assertTrue(c.send(Operation.LIST_STATIONS, null).isOk());
            assertEquals(1, server.received().size());
        }
    }

    @Test
    void sendingAfterCloseFailsCleanly() throws Exception {
        try (FakeServer server = new FakeServer(FakeServer.echo())) {
            ServerConnection c = connect(server);
            c.close();

            ServerConnectionException e = assertThrows(ServerConnectionException.class,
                    () -> c.send(Operation.LIST_STATIONS, null));

            assertTrue(e.connectionLost());
            assertFalse(c.isOpen());
            c.close(); // a doua închidere nu face rău
        }
    }

    @Test
    void theServerGoingAwayBetweenRequestsIsReportedOnTheNextOne() throws Exception {
        FakeServer server = new FakeServer(FakeServer.echo());
        ServerConnection c = connect(server);
        assertTrue(c.send(Operation.LIST_STATIONS, null).isOk());

        server.close();

        assertThrows(ServerConnectionException.class, () -> c.send(Operation.LIST_STATIONS, null));
        assertFalse(c.isOpen());
    }
}