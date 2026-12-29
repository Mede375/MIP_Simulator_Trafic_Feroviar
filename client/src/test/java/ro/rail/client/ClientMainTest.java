package ro.rail.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;
import ro.rail.client.net.FakeServer;
import ro.rail.common.protocol.Operation;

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
    void hostAndPortFromTheCommandLineAreUsedAndTheMenuOpens() throws Exception {
        try (FakeServer server = new FakeServer(FakeServer.echo())) {
            int code = run("0\n", "127.0.0.1", String.valueOf(server.port()));

            assertEquals(0, code);
            assertTrue(out().contains("Conectat la 127.0.0.1:" + server.port()), out());
            assertTrue(out().contains("Simulator trafic feroviar - neautentificat"), out());
        }
    }

    @Test
    void commandsTypedInTheCommandLineModeReachTheServer() throws Exception {
        try (FakeServer server = new FakeServer(FakeServer.echo())) {
            int code = run("12\nstations\nmenu\n0\n", "127.0.0.1", String.valueOf(server.port()));

            assertEquals(0, code);
            assertEquals(Operation.LIST_STATIONS, server.received().get(0).op());
        }
    }

    @Test
    void theServerDisconnectingEndsTheClientWithExitCodeOne() throws Exception {
        try (FakeServer server = new FakeServer((request, io, socket) -> false)) {
            int code = run("12\nstations\nstations\n", "127.0.0.1", String.valueOf(server.port()));

            assertEquals(1, code);
            assertTrue(out().contains("Conexiunea cu serverul s-a închis"), out());
        }
    }

    @Test
    void endOfInputEndsTheClientNormally() throws Exception {
        try (FakeServer server = new FakeServer(FakeServer.echo())) {
            assertEquals(0, run("", "127.0.0.1", String.valueOf(server.port())));
        }
    }
}