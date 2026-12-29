package ro.rail.client;

/**
 * Adresa serverului, din linia de comandă a clientului:
 * <pre>
 *   ClientMain                      → localhost:5000
 *   ClientMain HOST                 → HOST:5000
 *   ClientMain HOST PORT            → HOST:PORT
 *   ClientMain --host H --port P    (și --host=H, --port=P)
 *   ClientMain --help
 * </pre>
 */
public record ClientConfig(String host, int port, boolean help) {

    public static final String DEFAULT_HOST = "localhost";
    public static final int DEFAULT_PORT = 5000;

    public static final String USAGE = """
            Utilizare: ClientMain [HOST [PORT]] | [--host HOST] [--port PORT]
              HOST     adresa serverului (implicit localhost)
              PORT     portul serverului (implicit 5000)
              --help   afișează acest text""";

    /** @throws IllegalArgumentException pentru opțiune necunoscută, valoare lipsă sau port invalid */
    public static ClientConfig parse(String[] args) {
        String host = DEFAULT_HOST;
        int port = DEFAULT_PORT;
        boolean help = false;
        int positional = 0;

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
                case "--host" -> {
                    host = value(name, inline, a, i);
                    i += inline == null ? 1 : 0;
                }
                case "--port" -> {
                    port = port(value(name, inline, a, i));
                    i += inline == null ? 1 : 0;
                }
                default -> {
                    if (arg.startsWith("-")) {
                        throw new IllegalArgumentException("Opțiune necunoscută: " + arg);
                    }
                    positional++;
                    if (positional == 1) {
                        host = arg;
                    } else if (positional == 2) {
                        port = port(arg);
                    } else {
                        throw new IllegalArgumentException("Prea multe argumente: " + arg);
                    }
                }
            }
        }
        return new ClientConfig(host, port, help);
    }

    private static String value(String name, String inline, String[] args, int index) {
        if (inline != null) {
            if (inline.isBlank()) {
                throw new IllegalArgumentException("Opțiunea " + name + " are nevoie de o valoare");
            }
            return inline;
        }
        if (index + 1 >= args.length || args[index + 1].startsWith("--")) {
            throw new IllegalArgumentException("Opțiunea " + name + " are nevoie de o valoare");
        }
        return args[index + 1];
    }

    private static int port(String text) {
        try {
            int p = Integer.parseInt(text.trim());
            if (p < 1 || p > 65535) {
                throw new IllegalArgumentException("Portul trebuie să fie între 1 și 65535, primit: " + text);
            }
            return p;
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("Portul trebuie să fie un număr, primit: " + text);
        }
    }
}