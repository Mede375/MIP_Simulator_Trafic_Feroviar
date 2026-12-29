package ro.rail.server;

import java.nio.file.Path;
import java.util.Map;
import ro.rail.server.auth.AdminCredentials;
import ro.rail.server.importer.ImportMode;

/**
 * Configurarea serverului, din linia de comandă.
 *
 * <pre>
 *   --port N              portul TCP (implicit 5000; 0 = un port liber ales de sistem)
 *   --db FIȘIER           fișierul SQLite (implicit rail.db, în directorul curent)
 *   --data FIȘIER         fișierul JSON de import (implicit data/exemplu_import.json)
 *   --init                importă datele din JSON într-o bază goală
 *   --reset               șterge datele existente și le importă din nou
 *   --admin-user NUME     creează administratorul inițial (împreună cu --admin-password)
 *   --admin-password PAROLĂ
 *   --max-clients N       numărul maxim de clienți simultani (implicit 64)
 *   --idle-timeout SEC    închide conexiunile fără cereri după atâtea secunde (implicit 0 = niciodată)
 *   --help                afișează acest text
 * </pre>
 * Administratorul inițial se poate da și prin variabilele de mediu {@code RAIL_ADMIN_USER} și
 * {@code RAIL_ADMIN_PASSWORD}.
 *
 * @param importMode {@code null} dacă nu s-a cerut import
 */
public record ServerConfig(int port, Path dbFile, Path dataFile, ImportMode importMode,
                           AdminCredentials admin, int maxClients, int idleTimeoutSeconds, boolean help) {

    public static final int DEFAULT_PORT = 5000;
    public static final String DEFAULT_DB = "rail.db";
    public static final String DEFAULT_DATA = "data/exemplu_import.json";

    public static final String USAGE = """
            Utilizare: ServerMain [opțiuni]
              --port N                 portul TCP (implicit 5000)
              --db FIȘIER              fișierul SQLite (implicit rail.db)
              --data FIȘIER            fișierul JSON de import (implicit data/exemplu_import.json)
              --init                   importă datele din JSON într-o bază goală
              --reset                  șterge datele existente și le importă din nou
              --admin-user NUME        creează administratorul inițial (cu --admin-password, minim 8 caractere)
              --admin-password PAROLĂ
              --max-clients N          clienți simultani (implicit 64)
              --idle-timeout SEC       închide conexiunile inactive după SEC secunde (implicit 0 = niciodată)
              --help                   afișează acest text
            Administratorul se poate da și prin RAIL_ADMIN_USER / RAIL_ADMIN_PASSWORD.""";

    /**
     * @throws IllegalArgumentException pentru opțiune necunoscută, valoare lipsă sau invalidă, ori dacă
     *                                  se cer și {@code --init}, și {@code --reset}
     */
    public static ServerConfig parse(String[] args, Map<String, String> env) {
        int port = DEFAULT_PORT;
        String db = DEFAULT_DB;
        String data = DEFAULT_DATA;
        ImportMode mode = null;
        int maxClients = ro.rail.server.net.RailServer.DEFAULT_MAX_CLIENTS;
        int idle = 0;
        boolean help = false;

        String[] a = args == null ? new String[0] : args;
        for (int i = 0; i < a.length; i++) {
            String arg = a[i];
            String name = arg;
            String inline = null;
            int eq = arg.indexOf('=');
            if (arg.startsWith("--") && eq > 0) {
                name = arg.substring(0, eq);
                inline = arg.substring(eq + 1);
            }
            switch (name) {
                case "--help", "-h" -> help = true;
                case "--init" -> mode = setMode(mode, ImportMode.INIT);
                case "--reset" -> mode = setMode(mode, ImportMode.RESET);
                case "--port" -> {
                    String v = value(name, inline, a, i);
                    i += inline == null ? 1 : 0;
                    port = number(name, v, 0, 65535);
                }
                case "--max-clients" -> {
                    String v = value(name, inline, a, i);
                    i += inline == null ? 1 : 0;
                    maxClients = number(name, v, 1, 100_000);
                }
                case "--idle-timeout" -> {
                    String v = value(name, inline, a, i);
                    i += inline == null ? 1 : 0;
                    idle = number(name, v, 0, 86_400);
                }
                case "--db" -> {
                    db = value(name, inline, a, i);
                    i += inline == null ? 1 : 0;
                }
                case "--data" -> {
                    data = value(name, inline, a, i);
                    i += inline == null ? 1 : 0;
                }
                case AdminCredentials.ARG_USER, AdminCredentials.ARG_PASSWORD -> {
                    value(name, inline, a, i); // îl citește AdminCredentials; aici doar îl sărim
                    i += inline == null ? 1 : 0;
                }
                default -> throw new IllegalArgumentException("Opțiune necunoscută: " + arg);
            }
        }
        return new ServerConfig(port, Path.of(db), Path.of(data), mode,
                AdminCredentials.fromArgs(a, env), maxClients, idle, help);
    }

    private static ImportMode setMode(ImportMode current, ImportMode requested) {
        if (current != null && current != requested) {
            throw new IllegalArgumentException("--init și --reset nu se pot folosi împreună");
        }
        return requested;
    }

    private static String value(String name, String inline, String[] args, int index) {
        if (inline != null) {
            if (inline.isEmpty()) {
                throw new IllegalArgumentException("Opțiunea " + name + " are nevoie de o valoare");
            }
            return inline;
        }
        if (index + 1 >= args.length || args[index + 1].startsWith("--")) {
            throw new IllegalArgumentException("Opțiunea " + name + " are nevoie de o valoare");
        }
        return args[index + 1];
    }

    private static int number(String name, String text, int min, int max) {
        try {
            int n = Integer.parseInt(text.trim());
            if (n < min || n > max) {
                throw new IllegalArgumentException(
                        "Opțiunea " + name + " trebuie să fie între " + min + " și " + max + ", primit: " + text);
            }
            return n;
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("Opțiunea " + name + " trebuie să fie un număr, primit: " + text);
        }
    }
}