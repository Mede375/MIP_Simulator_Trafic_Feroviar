package ro.rail.client.ui;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.PrintStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import ro.rail.client.command.CommandParser;
import ro.rail.client.command.CommandSyntaxException;
import ro.rail.client.command.ParsedCommand;
import ro.rail.client.net.ServerConnection;
import ro.rail.client.net.ServerConnectionException;
import ro.rail.common.protocol.Operation;
import ro.rail.common.protocol.Response;

/**
 * Meniul interactiv al clientului. Întreabă ce are nevoie, verifică local forma datelor (prin
 * {@link CommandParser}), trimite cererea și lasă {@link ResponsePrinter} să arate rezultatul. Nu conține nicio
 * regulă de simulare: întârzierile, conflictele, ocuparea și drepturile sunt hotărâte de server.
 *
 * <p>Meniul arată doar opțiunile pentru care serverul a dat permisiunea la autentificare (serverul le verifică
 * oricum la fiecare cerere). Opțiunea „Linie de comandă” deschide modul avansat din T29.
 */
public final class MenuController {

    private static final String VIEW = "VIEW_NETWORK";
    private static final String DELAY = "ENTER_DELAY";
    private static final String EDIT = "EDIT_NETWORK";
    private static final String USERS = "MANAGE_USERS";
    private static final String REPORTS = "GENERATE_REPORTS";

    private record Item(int number, String label, String permission, boolean loggedOutOnly) {
        boolean visible(ServerConnection connection) {
            if (loggedOutOnly) {
                return !connection.isLoggedIn();
            }
            return permission == null || connection.isLoggedIn() && connection.hasPermission(permission);
        }
    }

    private static final List<Item> ITEMS = List.of(
            new Item(1, "Autentificare", null, true),
            new Item(2, "Gări", VIEW, false),
            new Item(3, "Trenuri (situația circulației)", VIEW, false),
            new Item(4, "Traseul unui tren", VIEW, false),
            new Item(5, "Orarul unui tren (planificat și efectiv)", VIEW, false),
            new Item(6, "Ocuparea unei gări", VIEW, false),
            new Item(7, "Conflicte de capacitate", VIEW, false),
            new Item(8, "Înregistrează o întârziere", DELAY, false),
            new Item(9, "Trece la ziua următoare", EDIT, false),
            new Item(10, "Utilizatori", USERS, false),
            new Item(11, "Raport", REPORTS, false),
            new Item(12, "Linie de comandă (avansat)", null, false),
            new Item(13, "Deconectare", "", false),
            new Item(0, "Ieșire", null, false));

    private final ServerConnection connection;
    private final BufferedReader in;
    private final PrintStream out;
    private final ResponsePrinter printer;
    private boolean endOfInput;
    private boolean lost;

    public MenuController(ServerConnection connection, BufferedReader in, PrintStream out) {
        this.connection = Objects.requireNonNull(connection, "connection");
        this.in = Objects.requireNonNull(in, "in");
        this.out = Objects.requireNonNull(out, "out");
        this.printer = new ResponsePrinter(out);
    }

    /** @return 0 la ieșire normală, 1 dacă s-a pierdut conexiunea cu serverul */
    public int run() {
        while (true) {
            printMenu();
            String choice = ask("Alegere:");
            if (choice == null) {
                return 0;
            }
            boolean exit = handle(choice.trim());
            if (lost) {
                printer.info("");
                printer.info("Conexiunea cu serverul s-a închis. Porniți din nou clientul după ce serverul rulează.");
                return 1;
            }
            if (exit || endOfInput) {
                return 0;
            }
        }
    }

    // ---- meniul ------------------------------------------------------------------------------------

    private void printMenu() {
        String who = connection.isLoggedIn()
                ? connection.username() + " (" + connection.role() + ")" : "neautentificat";
        out.println();
        out.println("==============================================");
        out.println(" Simulator trafic feroviar - " + who);
        out.println("==============================================");
        for (Item item : ITEMS) {
            if (isShown(item)) {
                out.printf("%3d. %s%n", item.number(), item.label());
            }
        }
    }

    private boolean isShown(Item item) {
        if (item.number() == 13) {
            return connection.isLoggedIn();
        }
        return item.visible(connection);
    }

    /** @return {@code true} pentru ieșire */
    private boolean handle(String choice) {
        int number;
        try {
            number = Integer.parseInt(choice);
        } catch (NumberFormatException e) {
            printer.error(choice.isEmpty() ? "Alegeți o opțiune din meniu (scrieți numărul ei)."
                    : "Opțiune necunoscută: \"" + choice + "\". Scrieți numărul unei opțiuni din meniu.");
            return false;
        }
        Item item = ITEMS.stream().filter(i -> i.number() == number).findFirst().orElse(null);
        if (item == null || !isShown(item)) {
            printer.error(item != null && item.permission() != null && !connection.isLoggedIn()
                    ? "Autentificați-vă mai întâi (opțiunea 1)."
                    : "Opțiunea " + number + " nu este disponibilă.");
            return false;
        }
        switch (number) {
            case 0 -> {
                return true;
            }
            case 1 -> login();
            case 2 -> send(Operation.LIST_STATIONS, null);
            case 3 -> send(Operation.LIST_TRAINS, null);
            case 4 -> trainAction("Traseul trenului", Operation.GET_ROUTE);
            case 5 -> trainAction("Orarul trenului", Operation.GET_SCHEDULE);
            case 6 -> occupancy();
            case 7 -> conflicts();
            case 8 -> delay();
            case 9 -> advanceDay();
            case 10 -> send(Operation.LIST_USERS, null);
            case 11 -> report();
            case 12 -> commandMode();
            case 13 -> send(Operation.LOGOUT, null);
            default -> printer.error("Opțiunea " + number + " nu este disponibilă.");
        }
        return false;
    }

    // ---- acțiuni -----------------------------------------------------------------------------------

    private void login() {
        String user = ask("Utilizator:");
        if (user == null || user.isBlank()) {
            return;
        }
        String password = ask("Parolă:");
        if (password == null) {
            return;
        }
        run("login", user.trim(), password);
    }

    private void trainAction(String title, Operation operation) {
        String train = pickTrain(title, false);
        if (train == null || train.isEmpty()) {
            return;
        }
        run(operation == Operation.GET_ROUTE ? "route" : "schedule", train);
    }

    private void occupancy() {
        String station = pickStation("Ocuparea gării", false);
        if (station == null || station.isEmpty()) {
            return;
        }
        String time = ask("Ora HH:MM (Enter = ora curentă a simulării):");
        if (time == null) {
            return;
        }
        if (time.isBlank()) {
            run("occupancy", station);
        } else {
            run("occupancy", station, time.trim());
        }
    }

    private void conflicts() {
        String date = ask("Data AAAA-LL-ZZ (Enter = ziua curentă):");
        if (date == null) {
            return;
        }
        String station = pickStation("Conflicte în gara", true);
        if (station == null) {
            return;
        }
        String train = pickTrain("Conflicte pentru trenul", true);
        if (train == null) {
            return;
        }
        List<String> args = new ArrayList<>();
        if (!date.isBlank()) {
            args.add("date=" + date.trim());
        }
        if (!station.isEmpty()) {
            args.add("station=" + station);
        }
        if (!train.isEmpty()) {
            args.add("train=" + train);
        }
        run("conflicts", args.toArray(new String[0]));
    }

    private void delay() {
        String train = pickTrain("Întârziere pentru trenul", false);
        if (train == null || train.isEmpty()) {
            return;
        }
        String station = pickStation("Întârziere în gara", false);
        if (station == null || station.isEmpty()) {
            return;
        }
        String minutes = ask("Minute de întârziere (număr întreg, minim 1):");
        if (minutes == null || minutes.isBlank()) {
            return;
        }
        run("delay", train, station, minutes.trim());
    }

    private void advanceDay() {
        String answer = ask("Treceți la ziua următoare? Ceasul simulării revine la 00:00. (da/nu):");
        if (answer != null && isYes(answer)) {
            send(Operation.ADVANCE_DAY, null);
        } else if (answer != null) {
            printer.info("Anulat.");
        }
    }

    private void report() {
        printer.info("Perioada raportului: 1. Ziua curentă  2. Ultima săptămână");
        String period = ask("Alegere:");
        if (period == null || period.isBlank()) {
            return;
        }
        String periodCode = switch (period.trim()) {
            case "1" -> "DAY";
            case "2" -> "WEEK";
            default -> null;
        };
        if (periodCode == null) {
            printer.error("Alegeți 1 sau 2.");
            return;
        }
        printer.info("Formatul raportului: 1. Markdown  2. PDF");
        String format = ask("Alegere:");
        if (format == null || format.isBlank()) {
            return;
        }
        String formatCode = switch (format.trim()) {
            case "1" -> "MARKDOWN";
            case "2" -> "PDF";
            default -> null;
        };
        if (formatCode == null) {
            printer.error("Alegeți 1 sau 2.");
            return;
        }
        JsonObject params = new JsonObject();
        params.addProperty("period", periodCode);
        params.addProperty("format", formatCode);
        send(Operation.GENERATE_REPORT, params);
    }

    /** Modul avansat: comenzile din {@link CommandParser}, până la {@code exit} sau {@code menu}. */
    private void commandMode() {
        printer.info("");
        printer.info("Linie de comandă. Scrieți help pentru comenzi; exit sau menu revine la meniu.");
        while (!endOfInput && !lost) {
            String line = ask("cmd>");
            if (line == null) {
                return;
            }
            if (line.trim().equalsIgnoreCase("menu")) {
                return;
            }
            Optional<ParsedCommand> parsed;
            try {
                parsed = CommandParser.parse(line);
            } catch (CommandSyntaxException e) {
                printer.error(e.getMessage());
                continue;
            }
            if (parsed.isEmpty()) {
                continue;
            }
            ParsedCommand command = parsed.get();
            switch (command.kind()) {
                case EXIT -> {
                    return;
                }
                case HELP -> printer.info(CommandParser.HELP);
                case REQUEST -> send(command.operation(), command.params());
            }
        }
    }

    // ---- alegerea gării și a trenului --------------------------------------------------------------

    /**
     * Arată gările numerotate și cere una (număr sau cod).
     *
     * @return codul ales; {@code ""} dacă s-a apăsat Enter și alegerea e opțională; {@code null} dacă s-a renunțat
     *         sau lista nu s-a putut obține
     */
    private String pickStation(String title, boolean optional) {
        Response r = fetch(Operation.LIST_STATIONS);
        if (r == null) {
            return null;
        }
        List<String> codes = new ArrayList<>();
        out.println();
        out.println(title + ":");
        int i = 1;
        for (JsonElement e : array(r.data(), "stations")) {
            JsonObject s = e.getAsJsonObject();
            codes.add(s.get("id").getAsString());
            out.printf("%3d. %s  %s%n", i++, s.get("id").getAsString(), textOf(s, "name"));
        }
        return choose("Gara (număr sau cod" + (optional ? ", Enter = toate" : ", Enter = renunțare") + "):",
                codes, optional);
    }

    private String pickTrain(String title, boolean optional) {
        Response r = fetch(Operation.LIST_TRAINS);
        if (r == null) {
            return null;
        }
        List<String> codes = new ArrayList<>();
        out.println();
        out.println(title + ":");
        int i = 1;
        for (JsonElement e : array(r.data(), "trains")) {
            JsonObject t = e.getAsJsonObject();
            codes.add(t.get("id").getAsString());
            out.printf("%3d. %s  %s  (%s -> %s)%n", i++, t.get("id").getAsString(), textOf(t, "name"),
                    textOf(t, "from"), textOf(t, "to"));
        }
        return choose("Trenul (număr sau cod" + (optional ? ", Enter = toate" : ", Enter = renunțare") + "):",
                codes, optional);
    }

    private String choose(String prompt, List<String> codes, boolean optional) {
        String answer = ask(prompt);
        if (answer == null) {
            return null;
        }
        answer = answer.trim();
        if (answer.isEmpty()) {
            return optional ? "" : null;
        }
        try {
            int index = Integer.parseInt(answer);
            if (index >= 1 && index <= codes.size()) {
                return codes.get(index - 1);
            }
        } catch (NumberFormatException ignored) {
            // un cod, nu un număr din listă
        }
        return answer;
    }

    // ---- cereri ------------------------------------------------------------------------------------

    /** Construiește comanda prin {@link CommandParser} (cu verificarea locală) și o trimite. */
    private void run(String name, String... args) {
        StringBuilder line = new StringBuilder(name);
        for (String arg : args) {
            line.append(' ').append(quote(arg));
        }
        Optional<ParsedCommand> parsed;
        try {
            parsed = CommandParser.parse(line.toString());
        } catch (CommandSyntaxException e) {
            printer.error(e.getMessage());
            return;
        }
        parsed.ifPresent(c -> send(c.operation(), c.params()));
    }

    private void send(Operation operation, JsonObject params) {
        try {
            printer.show(operation, connection.send(operation, params));
        } catch (ServerConnectionException e) {
            printer.error(e.getMessage());
            lost |= e.connectionLost();
        }
    }

    /** Cerere pentru liste ajutătoare: nu afișează răspunsul, doar erorile. */
    private Response fetch(Operation operation) {
        try {
            Response r = connection.send(operation, null);
            if (!r.isOk()) {
                printer.error(operation, r);
                return null;
            }
            return r;
        } catch (ServerConnectionException e) {
            printer.error(e.getMessage());
            lost |= e.connectionLost();
            return null;
        }
    }

    // ---- intrare -----------------------------------------------------------------------------------

    /** @return linia citită sau {@code null} la sfârșitul intrării */
    private String ask(String prompt) {
        out.print(prompt + " ");
        out.flush();
        try {
            String line = in.readLine();
            if (line == null) {
                endOfInput = true;
            }
            return line;
        } catch (IOException e) {
            endOfInput = true;
            return null;
        }
    }

    private static boolean isYes(String answer) {
        String a = answer.trim().toLowerCase(Locale.ROOT);
        return a.equals("da") || a.equals("d") || a.equals("y") || a.equals("yes");
    }

    private static String quote(String arg) {
        return "\"" + arg.replace("\\", "\\\\").replace("\"", "\\\"") + "\"";
    }

    private static JsonArray array(JsonObject o, String key) {
        JsonElement e = o == null ? null : o.get(key);
        return e != null && e.isJsonArray() ? e.getAsJsonArray() : new JsonArray();
    }

    private static String textOf(JsonObject o, String key) {
        JsonElement e = o.get(key);
        return e == null || e.isJsonNull() ? "" : e.getAsString();
    }
}