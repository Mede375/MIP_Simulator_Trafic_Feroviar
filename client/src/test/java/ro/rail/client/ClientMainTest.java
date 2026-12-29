package ro.rail.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonObject;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;
import ro.rail.client.net.FakeServer;
import ro.rail.common.protocol.ErrorCode;
import ro.rail.common.protocol.Operation;
import ro.rail.common.protocol.Response;

class ClientMainTest {

    private final ByteArrayOutputStream outBytes = new ByteArrayOutputStream();
    private final ByteArrayOutputStream errBytes = new ByteArrayOutputStream();

    private int run(String input, String... args) {
        PrintStream out = new PrintStream(outBytes, true, StandardCharsets.UTF_8);
        PrintStream err = new PrintStream(errBytes, true, StandardCharsets.UTF_8);
        return ClientMain.run(args, new ByteArrayInputStream(input.getBytes(StandardCharsets.UTF_8)), out, err);
    }

    private String out() {
        return outBytes.toString(StandardCharsets.UTF_8);
    }

    private String err() {
        return errBytes.toString(StandardCharsets.UTF_8);
    }

    @Test
    void helpPrintsTheUsageWithoutConnecting() {
        assertEquals(0, run("", "--help"));
        assertTrue(out().contains("Utilizare"));
    }

    @Test
    void wrongArgumentsGiveExitCodeTwo() {
        assertEquals(2, run("", "--port", "abc"));
        assertTrue(err().contains("Eroare"));
        assertTrue(err().contains("Utilizare"));
    }

    @Test
    void anUnreachableServerGivesAClearMessageAndExitCodeOne() throws IOException {
        int freePort;
        try (ServerSocket s = new ServerSocket(0)) {
            freePort = s.getLocalPort();
        }

        assertEquals(1, run("", "127.0.0.1", String.valueOf(freePort)));
        assertTrue(err().contains("Nu mă pot conecta"), err());
    }

    @Test
    void hostAndPortFromTheCommandLineAreUsedAndCommandsRoundTrip() throws Exception {
        try (FakeServer server = new FakeServer(FakeServer.echo())) {
            int code = run("stations\nexit\n", "127.0.0.1", String.valueOf(server.port()));

            assertEquals(0, code);
            assertTrue(out().contains("Conectat la 127.0.0.1:" + server.port()), out());
            assertTrue(out().contains("\"echo\": \"LIST_STATIONS\""), out());
            assertEquals(Operation.LIST_STATIONS, server.received().get(0).op());
        }
    }

    @Test
    void invalidCommandsAreRejectedLocallyAndNothingIsSent() throws Exception {
        try (FakeServer server = new FakeServer(FakeServer.echo())) {
            int code = run("delay IR1621 PLO zece\nzboara\n\nexit\n", "127.0.0.1", String.valueOf(server.port()));

            assertEquals(0, code);
            assertTrue(err().contains("Minutele trebuie să fie un număr întreg"), err());
            assertTrue(err().contains("Comandă necunoscută"), err());
            assertTrue(server.received().isEmpty());
        }
    }

    @Test
    void serverErrorsAreShownWithTheirCode() throws Exception {
        FakeServer.Behavior behavior = (request, io, socket) -> {
            io.send(Response.error(request.id(), ErrorCode.FORBIDDEN, "Nu aveți dreptul"));
            return true;
        };
        try (FakeServer server = new FakeServer(behavior)) {
            int code = run("advance-day\nexit\n", "127.0.0.1", String.valueOf(server.port()));

            assertEquals(0, code);
            assertTrue(err().contains("FORBIDDEN"), err());
            assertTrue(err().contains("Nu aveți dreptul"), err());
        }
    }

    @Test
    void theServerDisconnectingEndsTheClientCleanly() throws Exception {
        FakeServer.Behavior behavior = (request, io, socket) -> false;
        try (FakeServer server = new FakeServer(behavior)) {
            int code = run("stations\nstations\n", "127.0.0.1", String.valueOf(server.port()));

            assertEquals(1, code);
            assertTrue(err().contains("închis"), err());
        }
    }

    @Test
    void endOfInputEndsTheClientNormally() throws Exception {
        try (FakeServer server = new FakeServer(FakeServer.echo())) {
            assertEquals(0, run("", "127.0.0.1", String.valueOf(server.port())));
        }
    }

    @Test
    void thePromptShowsTheUserAfterLogin() throws Exception {
        FakeServer.Behavior behavior = (request, io, socket) -> {
            JsonObject d = new JsonObject();
            d.addProperty("token", "t");
            d.addProperty("username", "admin");
            d.addProperty("role", "ADMIN");
            io.send(Response.ok(request.id(), d));
            return true;
        };
        try (FakeServer server = new FakeServer(behavior)) {
            run("login admin Parola#123\nexit\n", "127.0.0.1", String.valueOf(server.port()));

            assertTrue(out().contains("admin> "), out());
        }
    }
}