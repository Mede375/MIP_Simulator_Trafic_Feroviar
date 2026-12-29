package ro.rail.server;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.net.InetAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Serverul întreg, peste SQLite real și socket-uri reale: import, autentificare, operații, repornire. */
class ServerAppTest {

    private static final String DATA = """
            {
              "stations": [
                { "id": "BRV", "name": "Brașov", "platforms": 4 },
                { "id": "PLO", "name": "Ploiești Sud", "platforms": 5 },
                { "id": "BUC", "name": "București Nord", "platforms": 8 }
              ],
              "trains": [
                { "id": "IR1621", "name": "Intercity", "stops": [
                    { "station": "BRV", "departure": "08:00" },
                    { "station": "PLO", "arrival": "09:40", "departure": "09:43" },
                    { "station": "BUC", "arrival": "10:30" } ] },
                { "id": "R2002", "stops": [
                    { "station": "BUC", "departure": "09:00" },
                    { "station": "BRV", "arrival": "12:10" } ] }
              ]
            }""";

    @TempDir
    Path dir;

    private Path dbFile() {
        return dir.resolve("rail.db");
    }

    private Path dataFile(String json) throws IOException {
        Path file = dir.resolve("import.json");
        Files.writeString(file, json, StandardCharsets.UTF_8);
        return file;
    }

    private ServerConfig config(String... args) throws IOException {
        dataFile(DATA);
        String[] base = {"--port", "0", "--db", dbFile().toString(), "--data", dir.resolve("import.json").toString()};
        String[] all = new String[base.length + args.length];
        System.arraycopy(base, 0, all, 0, base.length);
        System.arraycopy(args, 0, all, base.length, args.length);
        return ServerConfig.parse(all, Map.of());
    }

    private static ServerApp started(ServerConfig config) throws IOException {
        ServerApp app = ServerApp.create(config, Clock.systemDefaultZone());
        app.start();
        return app;
    }

    /** Client minimal: o cerere JSON pe linie, un răspuns JSON pe linie. */
    private static final class Client implements AutoCloseable {
        private final Socket socket;
        private final Writer out;
        private final BufferedReader in;
        private int nextId = 1;
        private String token;

        Client(int port) throws IOException {
            socket = new Socket(InetAddress.getLoopbackAddress(), port);
            socket.setSoTimeout(10_000);
            out = new OutputStreamWriter(socket.getOutputStream(), StandardCharsets.UTF_8);
            in = new BufferedReader(new InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8));
        }

        JsonObject call(String op, String paramsJson) throws IOException {
            JsonObject request = new JsonObject();
            request.addProperty("id", nextId++);
            request.addProperty("op", op);
            if (token != null) {
                request.addProperty("token", token);
            }
            request.add("params", JsonParser.parseString(paramsJson == null ? "{}" : paramsJson));
            out.write(request + "\n");
            out.flush();
            return JsonParser.parseString(in.readLine()).getAsJsonObject();
        }

        void login(String user, String password) throws IOException {
            JsonObject r = call("LOGIN", "{\"username\":\"" + user + "\",\"password\":\"" + password + "\"}");
            assertEquals("OK", r.get("status").getAsString(), r.toString());
            token = r.getAsJsonObject("data").get("token").getAsString();
        }

        @Override
        public void close() throws IOException {
            socket.close();
        }
    }

    @Test
    void initImportsTheJsonAndTheServerAnswersOverTheSocket() throws Exception {
        try (ServerApp app = started(config("--init", "--admin-user", "admin", "--admin-password", "Admin#2026"));
             Client client = new Client(app.port())) {
            client.login("admin", "Admin#2026");

            JsonObject stations = client.call("LIST_STATIONS", null).getAsJsonObject("data");
            assertEquals(3, stations.get("count").getAsInt());
            for (var e : stations.getAsJsonArray("stations")) {
                JsonObject station = e.getAsJsonObject();
                assertEquals(station.get("platforms").getAsInt(), station.get("capacity").getAsInt());
            }
            JsonObject trains = client.call("LIST_TRAINS", null).getAsJsonObject("data");
            assertEquals(2, trains.get("count").getAsInt());
            assertEquals(0, trains.get("delayed").getAsInt());
            JsonObject route = client.call("GET_ROUTE", "{\"train\":\"IR1621\"}").getAsJsonObject("data");
            assertEquals(3, route.getAsJsonArray("stops").size());
            JsonObject users = client.call("LIST_USERS", null).getAsJsonObject("data");
            assertEquals(1, users.get("count").getAsInt());
        }
    }

    @Test
    void aWrongPasswordIsRefusedAndUnknownOperationsNeedALogin() throws Exception {
        try (ServerApp app = started(config("--init", "--admin-user", "admin", "--admin-password", "Admin#2026"));
             Client client = new Client(app.port())) {
            JsonObject bad = client.call("LOGIN", "{\"username\":\"admin\",\"password\":\"gresita123\"}");
            assertEquals("ERROR", bad.get("status").getAsString());
            assertEquals("AUTH_REQUIRED", bad.get("code").getAsString());

            JsonObject noToken = client.call("LIST_STATIONS", null);
            assertEquals("AUTH_REQUIRED", noToken.get("code").getAsString());
        }
    }

    @Test
    void delaysSurviveARestartWithoutImporting() throws Exception {
        String date;
        try (ServerApp app = started(config("--init", "--admin-user", "admin", "--admin-password", "Admin#2026"));
             Client client = new Client(app.port())) {
            client.login("admin", "Admin#2026");
            // după ADVANCE_DAY ceasul simulării e 00:00, deci orice tren poate fi încă întârziat
            JsonObject advanced = client.call("ADVANCE_DAY", null);
            assertEquals("OK", advanced.get("status").getAsString(), advanced.toString());
            date = advanced.getAsJsonObject("data").get("date").getAsString();
            JsonObject delay = client.call("ADD_DELAY", "{\"train\":\"IR1621\",\"station\":\"PLO\",\"minutes\":12}");
            assertEquals("OK", delay.get("status").getAsString(), delay.toString());
        }

        // a doua pornire: fără --init, fără parametri de administrator
        try (ServerApp app = started(config());
             Client client = new Client(app.port())) {
            client.login("admin", "Admin#2026");
            JsonObject schedule = client.call("GET_SCHEDULE", "{\"train\":\"IR1621\"}").getAsJsonObject("data");
            assertEquals(date, schedule.get("date").getAsString());
            assertEquals(12, schedule.get("delay").getAsInt());
            assertEquals(1, client.call("LIST_TRAINS", null).getAsJsonObject("data").get("delayed").getAsInt());
        }
    }

    @Test
    void anUninitialisedDatabaseAsksForInit() throws Exception {
        ServerApp.StartupException e = assertThrows(ServerApp.StartupException.class,
                () -> ServerApp.create(config(), Clock.systemDefaultZone()));

        assertTrue(e.getMessage().contains("--init"), e.getMessage());
    }

    @Test
    void initOnAPopulatedDatabaseIsRefusedAndResetStartsOver() throws Exception {
        try (ServerApp first = started(config("--init", "--admin-user", "admin", "--admin-password", "Admin#2026"))) {
            // doar pornirea e de ajuns
        }

        ServerApp.StartupException e = assertThrows(ServerApp.StartupException.class,
                () -> ServerApp.create(config("--init"), Clock.systemDefaultZone()));
        assertTrue(e.getMessage().contains("--reset"), e.getMessage());

        try (ServerApp again = started(config("--reset"));
             Client client = new Client(again.port())) {
            client.login("admin", "Admin#2026"); // utilizatorii rămân după reset
            assertEquals(2, client.call("LIST_TRAINS", null).getAsJsonObject("data").get("count").getAsInt());
        }
    }

    @Test
    void invalidImportDataStopsTheStartupWithTheErrorsListed() throws Exception {
        ServerConfig config = config("--init");
        dataFile(DATA.replace("\"platforms\": 4", "\"platforms\": 0"));

        ServerApp.StartupException e = assertThrows(ServerApp.StartupException.class,
                () -> ServerApp.create(config, Clock.systemDefaultZone()));

        assertTrue(e.getMessage() != null && !e.getMessage().isBlank());
    }

    @Test
    void aTooShortAdminPasswordStopsTheStartup() throws Exception {
        ServerApp.StartupException e = assertThrows(ServerApp.StartupException.class,
                () -> ServerApp.create(config("--init", "--admin-user", "admin", "--admin-password", "scurta"),
                        Clock.systemDefaultZone()));

        assertTrue(e.getMessage().toLowerCase().contains("parol"), e.getMessage());
    }
}