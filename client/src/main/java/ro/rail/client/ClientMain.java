package ro.rail.client;

import com.google.gson.GsonBuilder;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.util.Optional;
import ro.rail.client.command.CommandParser;
import ro.rail.client.command.CommandSyntaxException;
import ro.rail.client.command.ParsedCommand;
import ro.rail.client.net.ServerConnection;
import ro.rail.client.net.ServerConnectionException;
import ro.rail.common.protocol.Response;

/**
 * Clientul textual: se conectează la server (host și port din linia de comandă), citește comenzi, le trimite și
 * afișează răspunsurile. Afișarea frumoasă și meniul vin la T30 (MenuController, ResponsePrinter); aici
 * răspunsurile se arată ca JSON formatat.
 */
public final class ClientMain {

    private ClientMain() {
    }

    public static void main(String[] args) {
        System.exit(run(args, System.in, System.out, System.err));
    }

    /** @return codul de ieșire: 0 normal, 1 dacă nu s-a putut conecta sau conexiunea a căzut, 2 pentru argumente greșite */
    static int run(String[] args, java.io.InputStream stdin, PrintStream out, PrintStream err) {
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
            out.println("Conectat la " + config.host() + ":" + config.port() + ". Scrieți help pentru comenzi.");
            return loop(connection, new BufferedReader(new InputStreamReader(stdin, StandardCharsets.UTF_8)), out, err);
        } catch (ServerConnectionException e) {
            err.println(e.getMessage());
            return 1;
        }
    }

    private static int loop(ServerConnection connection, BufferedReader in, PrintStream out, PrintStream err) {
        var gson = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();
        while (true) {
            out.print(connection.isLoggedIn() ? connection.username() + "> " : "> ");
            out.flush();
            String line;
            try {
                line = in.readLine();
            } catch (IOException e) {
                return 0;
            }
            if (line == null) {
                return 0;
            }
            Optional<ParsedCommand> parsed;
            try {
                parsed = CommandParser.parse(line);
            } catch (CommandSyntaxException e) {
                err.println("Eroare: " + e.getMessage());
                continue;
            }
            if (parsed.isEmpty()) {
                continue;
            }
            ParsedCommand command = parsed.get();
            switch (command.kind()) {
                case EXIT -> {
                    return 0;
                }
                case HELP -> out.println(CommandParser.HELP);
                case REQUEST -> {
                    try {
                        Response r = connection.send(command.operation(), command.params());
                        if (r.isOk()) {
                            out.println(gson.toJson(r.data()));
                        } else {
                            err.println("Eroare " + r.code() + ": " + r.message());
                        }
                    } catch (ServerConnectionException e) {
                        err.println(e.getMessage());
                        if (e.connectionLost()) {
                            err.println("Conexiunea s-a închis. Porniți din nou clientul după ce serverul rulează.");
                            return 1;
                        }
                    }
                }
            }
        }
    }
}