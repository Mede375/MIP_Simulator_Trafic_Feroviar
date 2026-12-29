package ro.rail.client.command;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Pattern;
import ro.rail.common.protocol.Operation;

/**
 * Transformă o linie scrisă de utilizator într-o comandă pentru server, verificând local forma ei (număr de
 * argumente, numere întregi, oră, dată). Ce nu e corect se respinge aici, cu un mesaj clar, fără să ajungă la
 * server. Regulile de domeniu (tren inexistent, întârziere care depășește ziua, drepturi) rămân ale serverului.
 *
 * <pre>
 *   help [comandă]                     exit
 *   login UTILIZATOR PAROLĂ            logout
 *   stations                           station ID
 *   trains                             train ID            route ID
 *   schedule TREN                      delay TREN GARĂ MINUTE
 *   conflicts [date=AAAA-LL-ZZ] [station=GARĂ] [train=TREN]
 *   occupancy GARĂ [HH:MM]             advance-day         users
 *   raw OPERAȚIE [{json}]              (orice operație a protocolului, cu parametri JSON)
 * </pre>
 * Argumentele cu spații se pun între ghilimele duble. Numele comenzilor nu țin cont de majuscule; există și
 * variante în română ({@code gari}, {@code intarziere}, ...), vezi {@link #HELP}.
 */
public final class CommandParser {

    private static final Pattern TIME = Pattern.compile("^([01]?\\d|2[0-3]):[0-5]\\d$");
    private static final Pattern ID = Pattern.compile("^[\\p{L}\\p{N}._-]{1,32}$");

    public static final String HELP = """
            Comenzi:
              login UTILIZATOR PAROLĂ            autentificare
              logout                             deconectare din cont
              stations (gari)                    lista gărilor, cu capacitatea fiecăreia
              station ID (gara ID)               detaliile unei gări
              trains (trenuri)                   trenurile, cu situația circulației de azi
              train ID (tren ID)                 detaliile unui tren
              route ID (traseu ID)               traseul unui tren, cu orele și întârzierile
              schedule TREN (orar TREN)          orarul planificat și cel efectiv de azi
              delay TREN GARĂ MINUTE             înregistrează o întârziere (minute > 0)
                (intarziere)
              conflicts [date=AAAA-LL-ZZ] [station=GARĂ] [train=TREN]
                (conflicte)                      conflictele de capacitate
              occupancy GARĂ [HH:MM]             ocuparea liniilor gării (implicit ora simulării)
                (ocupare)
              advance-day (ziua-urmatoare)       trece la ziua următoare (doar administrator)
              users (utilizatori)                lista utilizatorilor (doar administrator)
              raw OPERAȚIE [{json}]              orice operație a protocolului, cu parametri JSON
              help [comandă] (?)                 acest text
              exit (quit, iesire)                închide clientul
            Argumentele cu spații se scriu între ghilimele duble.""";

    private CommandParser() {
    }

    /**
     * @return comanda, sau gol pentru o linie goală
     * @throws CommandSyntaxException dacă linia nu e o comandă validă
     */
    public static Optional<ParsedCommand> parse(String line) throws CommandSyntaxException {
        if (line == null || line.isBlank()) {
            return Optional.empty();
        }
        String trimmed = line.trim();
        int space = firstWhitespace(trimmed);
        if (space > 0 && trimmed.substring(0, space).equalsIgnoreCase("raw")) {
            return Optional.of(rawCommand(trimmed.substring(space).trim())); // JSON-ul se păstrează exact cum e scris
        }
        List<String> tokens = tokenize(trimmed);
        String name = tokens.get(0).toLowerCase(Locale.ROOT);
        List<String> args = tokens.subList(1, tokens.size());

        return Optional.of(switch (name) {
            case "help", "?", "ajutor" -> {
                maxArgs(name, args, 1, "help [comandă]");
                yield ParsedCommand.help(args.isEmpty() ? null : args.get(0).toLowerCase(Locale.ROOT));
            }
            case "exit", "quit", "iesire", "ieșire" -> {
                noArgs(name, args, "exit");
                yield ParsedCommand.exit();
            }
            case "login" -> {
                exactArgs(name, args, 2, "login UTILIZATOR PAROLĂ");
                JsonObject p = new JsonObject();
                p.addProperty("username", args.get(0));
                p.addProperty("password", args.get(1));
                yield ParsedCommand.request(Operation.LOGIN, p);
            }
            case "logout" -> {
                noArgs(name, args, "logout");
                yield ParsedCommand.request(Operation.LOGOUT, null);
            }
            case "stations", "gari", "gări" -> {
                noArgs(name, args, "stations");
                yield ParsedCommand.request(Operation.LIST_STATIONS, null);
            }
            case "station", "gara", "gară" -> {
                exactArgs(name, args, 1, "station ID");
                yield ParsedCommand.request(Operation.GET_STATION, idParam("id", args.get(0), "gării"));
            }
            case "trains", "trenuri" -> {
                noArgs(name, args, "trains");
                yield ParsedCommand.request(Operation.LIST_TRAINS, null);
            }
            case "train", "tren" -> {
                exactArgs(name, args, 1, "train ID");
                yield ParsedCommand.request(Operation.GET_TRAIN, idParam("id", args.get(0), "trenului"));
            }
            case "route", "traseu" -> {
                exactArgs(name, args, 1, "route ID");
                yield ParsedCommand.request(Operation.GET_ROUTE, idParam("train", args.get(0), "trenului"));
            }
            case "schedule", "orar" -> {
                exactArgs(name, args, 1, "schedule TREN");
                yield ParsedCommand.request(Operation.GET_SCHEDULE, idParam("train", args.get(0), "trenului"));
            }
            case "delay", "intarziere", "întârziere" -> {
                exactArgs(name, args, 3, "delay TREN GARĂ MINUTE");
                JsonObject p = idParam("train", args.get(0), "trenului");
                p.addProperty("station", checkedId(args.get(1), "gării"));
                p.addProperty("minutes", positiveMinutes(args.get(2)));
                yield ParsedCommand.request(Operation.ADD_DELAY, p);
            }
            case "conflicts", "conflicte" -> ParsedCommand.request(Operation.LIST_CONFLICTS, conflictParams(args));
            case "occupancy", "ocupare" -> {
                minMaxArgs(name, args, 1, 2, "occupancy GARĂ [HH:MM]");
                JsonObject p = idParam("station", args.get(0), "gării");
                if (args.size() == 2) {
                    p.addProperty("time", checkedTime(args.get(1)));
                }
                yield ParsedCommand.request(Operation.GET_OCCUPANCY, p);
            }
            case "advance-day", "ziua-urmatoare", "ziua-următoare" -> {
                noArgs(name, args, "advance-day");
                yield ParsedCommand.request(Operation.ADVANCE_DAY, null);
            }
            case "users", "utilizatori" -> {
                noArgs(name, args, "users");
                yield ParsedCommand.request(Operation.LIST_USERS, null);
            }
            case "raw" -> rawCommand("");
            default -> throw new CommandSyntaxException(
                    "Comandă necunoscută: \"" + tokens.get(0) + "\". Scrieți help pentru lista comenzilor.");
        });
    }

    // ---- comenzi cu argumente mai complicate ------------------------------------------------------

    private static JsonObject conflictParams(List<String> args) throws CommandSyntaxException {
        JsonObject p = new JsonObject();
        for (String arg : args) {
            int eq = arg.indexOf('=');
            if (eq <= 0 || eq == arg.length() - 1) {
                throw new CommandSyntaxException("Argument nevalid pentru conflicts: \"" + arg
                        + "\". Forma corectă: conflicts [date=AAAA-LL-ZZ] [station=GARĂ] [train=TREN]");
            }
            String key = arg.substring(0, eq).toLowerCase(Locale.ROOT);
            String value = arg.substring(eq + 1);
            switch (key) {
                case "date", "data" -> p.addProperty("date", checkedDate(value));
                case "station", "gara", "gară" -> p.addProperty("station", checkedId(value, "gării"));
                case "train", "tren" -> p.addProperty("train", checkedId(value, "trenului"));
                default -> throw new CommandSyntaxException("Filtru necunoscut pentru conflicts: \"" + key
                        + "\". Filtre posibile: date, station, train");
            }
        }
        if (p.size() != args.size()) {
            throw new CommandSyntaxException("Fiecare filtru de la conflicts poate apărea o singură dată");
        }
        return p;
    }

    /** @param rest tot ce urmează după cuvântul {@code raw}: numele operației și, opțional, parametrii JSON */
    private static ParsedCommand rawCommand(String rest) throws CommandSyntaxException {
        if (rest.isEmpty()) {
            throw new CommandSyntaxException(
                    "Lipsesc argumente pentru raw. Forma corectă: raw OPERAȚIE [{json}]  (de exemplu: raw LIST_STATIONS)");
        }
        int space = firstWhitespace(rest);
        String opText = space < 0 ? rest : rest.substring(0, space);
        String json = space < 0 ? "" : rest.substring(space).trim();
        Operation op;
        try {
            op = Operation.fromString(opText);
        } catch (IllegalArgumentException e) {
            throw new CommandSyntaxException(e.getMessage() + ". Operațiile se văd cu: help");
        }
        JsonObject params = new JsonObject();
        if (!json.isEmpty()) {
            JsonElement element;
            try {
                element = JsonParser.parseString(json);
            } catch (JsonParseException e) {
                throw new CommandSyntaxException("Parametrii nu sunt JSON valid: " + json
                        + ". Cheile și textele se scriu între ghilimele duble, de exemplu {\"id\":\"BUC\"}");
            }
            if (!element.isJsonObject()) {
                throw new CommandSyntaxException(
                        "Parametrii trebuie să fie un obiect JSON, de forma {\"cheie\":\"valoare\"}");
            }
            params = element.getAsJsonObject();
        }
        return ParsedCommand.request(op, params);
    }

    private static int firstWhitespace(String text) {
        for (int i = 0; i < text.length(); i++) {
            if (Character.isWhitespace(text.charAt(i))) {
                return i;
            }
        }
        return -1;
    }

    // ---- verificări ------------------------------------------------------------------------------

    private static JsonObject idParam(String key, String value, String what) throws CommandSyntaxException {
        JsonObject p = new JsonObject();
        p.addProperty(key, checkedId(value, what));
        return p;
    }

    private static String checkedId(String value, String what) throws CommandSyntaxException {
        if (!ID.matcher(value).matches()) {
            throw new CommandSyntaxException("Codul " + what + " \"" + value
                    + "\" nu este valid: folosiți litere, cifre, punct, minus sau underscore (maxim 32 de caractere)");
        }
        return value;
    }

    private static int positiveMinutes(String text) throws CommandSyntaxException {
        int minutes;
        try {
            minutes = Integer.parseInt(text);
        } catch (NumberFormatException e) {
            throw new CommandSyntaxException("Minutele trebuie să fie un număr întreg, primit: \"" + text + "\"");
        }
        if (minutes <= 0) {
            throw new CommandSyntaxException("Întârzierea trebuie să fie de cel puțin 1 minut, primit: " + minutes);
        }
        return minutes;
    }

    private static String checkedTime(String text) throws CommandSyntaxException {
        if (!TIME.matcher(text).matches()) {
            throw new CommandSyntaxException("Ora trebuie să aibă forma HH:MM între 00:00 și 23:59, primit: \"" + text + "\"");
        }
        return text;
    }

    private static String checkedDate(String text) throws CommandSyntaxException {
        try {
            return LocalDate.parse(text).toString();
        } catch (DateTimeParseException e) {
            throw new CommandSyntaxException("Data trebuie să aibă forma AAAA-LL-ZZ (de exemplu 2026-12-29), primit: \"" + text + "\"");
        }
    }

    private static void noArgs(String name, List<String> args, String usage) throws CommandSyntaxException {
        if (!args.isEmpty()) {
            throw new CommandSyntaxException("Comanda " + name + " nu are argumente. Forma corectă: " + usage);
        }
    }

    private static void exactArgs(String name, List<String> args, int n, String usage) throws CommandSyntaxException {
        minMaxArgs(name, args, n, n, usage);
    }

    private static void maxArgs(String name, List<String> args, int max, String usage) throws CommandSyntaxException {
        minMaxArgs(name, args, 0, max, usage);
    }

    private static void minMaxArgs(String name, List<String> args, int min, int max, String usage)
            throws CommandSyntaxException {
        if (args.size() < min) {
            throw new CommandSyntaxException("Lipsesc argumente pentru " + name + ". Forma corectă: " + usage);
        }
        if (args.size() > max) {
            throw new CommandSyntaxException("Prea multe argumente pentru " + name + ". Forma corectă: " + usage);
        }
    }

    /** Împarte linia pe spații; textul între ghilimele duble rămâne un singur argument. */
    static List<String> tokenize(String line) throws CommandSyntaxException {
        List<String> tokens = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        boolean inQuotes = false;
        boolean hasToken = false;
        for (int i = 0; i < line.length(); i++) {
            char c = line.charAt(i);
            if (inQuotes) {
                if (c == '\\' && i + 1 < line.length() && (line.charAt(i + 1) == '"' || line.charAt(i + 1) == '\\')) {
                    current.append(line.charAt(++i));
                } else if (c == '"') {
                    inQuotes = false;
                } else {
                    current.append(c);
                }
            } else if (c == '"') {
                inQuotes = true;
                hasToken = true;
            } else if (Character.isWhitespace(c)) {
                if (hasToken) {
                    tokens.add(current.toString());
                    current.setLength(0);
                    hasToken = false;
                }
            } else {
                current.append(c);
                hasToken = true;
            }
        }
        if (inQuotes) {
            throw new CommandSyntaxException("Ghilimelele nu sunt închise în: " + line);
        }
        if (hasToken) {
            tokens.add(current.toString());
        }
        return tokens;
    }
}