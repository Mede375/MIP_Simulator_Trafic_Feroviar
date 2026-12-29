package ro.rail.client;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import ro.rail.client.net.ServerConnection;
import ro.rail.client.net.ServerConnectionException;
import ro.rail.client.ui.MenuController;

/**
 * Clientul textual: se conectează la server (host și port din linia de comandă) și deschide meniul.
 * Meniul și afișarea răspunsurilor sunt în {@link MenuController} și {@code ResponsePrinter}.
 */
public final class ClientMain {

    private ClientMain() {
    }

    public static void main(String[] args) {
        System.exit(run(args, System.in, System.out, System.err));
    }

    /** @return codul de ieșire: 0 normal, 1 dacă nu s-a putut conecta sau conexiunea a căzut, 2 pentru argumente greșite */
    static int run(String[] args, InputStream stdin, PrintStream out, PrintStream err) {
        ClientConfig config;
        try {
            config = ClientConfig.parse(args);
        } catch (IllegalArgumentException e) {
            err.println("Eroare: " + e.getMessage());
            err.println(ClientConfig.USAGE);
            return 2;
        }
        if (config.help()) {
            out.println(ClientConfig.USAGE);
            return 0;
        }
        try (ServerConnection connection = ServerConnection.connect(config.host(), config.port())) {
            out.println("Conectat la " + config.host() + ":" + config.port() + ".");
            BufferedReader in = new BufferedReader(new InputStreamReader(stdin, StandardCharsets.UTF_8));
            return new MenuController(connection, in, out).run();
        } catch (ServerConnectionException e) {
            err.println(e.getMessage());
            return 1;
        }
    }
}