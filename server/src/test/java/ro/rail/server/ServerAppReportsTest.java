package ro.rail.server;

import static org.junit.jupiter.api.Assertions.assertEquals;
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

/** Rapoartele cerute prin socket de la serverul întreg, peste SQLite real: fișierul apare în reports/. */
class ServerAppReportsTest {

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

    private ServerApp started() throws IOException {
        Files.writeString(dir.resolve("import.json"), DATA, StandardCharsets.UTF_8);
        ServerConfig config = ServerConfig.parse(new String[] {"--port", "0", "--db", dir.resolve("rail.db").toString(),
                "--data", dir.resolve("import.json").toString(), "--init",
                "--admin-user", "admin", "--admin-password", "Admin#2026"}, Map.of());
        ServerApp app = ServerApp.create(config, Clock.systemDefaultZone());
        app.start();
        return app;
    }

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

        void login() throws IOException {
            JsonObject r = call("LOGIN", "{\"username\":\"admin\",\"password\":\"Admin#2026\"}");
            assertEquals("OK", r.get("status").getAsString(), r.toString());
            token = r.getAsJsonObject("data").get("token").getAsString();
        }

        @Override
        public void close() throws IOException {
            socket.close();
        }
    }

    @Test
    void aPdfReportIsWrittenInTheReportsFolderNextToTheDatabase() throws Exception {
        try (ServerApp app = started(); Client client = new Client(app.port())) {
            client.login();

            JsonObject r = client.call("GENERATE_REPORT", "{\"period\":\"DAY\",\"format\":\"PDF\"}");

            assertEquals("OK", r.get("status").getAsString(), r.toString());
            Path file = Path.of(r.getAsJsonObject("data").get("path").getAsString());
            assertTrue(Files.isRegularFile(file), file.toString());
            assertEquals(dir.resolve("reports").toRealPath(), file.getParent().toRealPath());
            assertTrue(file.getFileName().toString().endsWith(".pdf"));
            assertEquals("%PDF-1.4", new String(Files.readAllBytes(file), 0, 8, StandardCharsets.ISO_8859_1));
        }
    }

    @Test
    void aDelayEnteredThroughTheServerShowsUpInTheMarkdownReport() throws Exception {
        try (ServerApp app = started(); Client client = new Client(app.port())) {
            client.login();
            // ceasul simulării e cel real, deci se trece la ziua următoare (00:00) ca întârzierea să fie acceptată
            assertEquals("OK", client.call("ADVANCE_DAY", null).get("status").getAsString());
            JsonObject delay = client.call("ADD_DELAY", "{\"train\":\"IR1621\",\"station\":\"PLO\",\"minutes\":10}");
            assertEquals("OK", delay.get("status").getAsString(), delay.toString());

            JsonObject r = client.call("GENERATE_REPORT", "{\"period\":\"WEEK\",\"format\":\"MARKDOWN\"}");

            assertEquals("OK", r.get("status").getAsString(), r.toString());
            String text = Files.readString(Path.of(r.getAsJsonObject("data").get("path").getAsString()),
                    StandardCharsets.UTF_8);
            assertTrue(text.contains("IR1621 - Intercity"), text);
            assertTrue(text.contains("+10 min"), text);
            assertTrue(text.contains("## Orar planificat vs efectiv"), text);
        }
    }

    @Test
    void withoutALoginTheReportIsRefusedAndNothingIsWritten() throws Exception {
        try (ServerApp app = started(); Client client = new Client(app.port())) {
            JsonObject r = client.call("GENERATE_REPORT", "{\"period\":\"DAY\",\"format\":\"PDF\"}");

            assertEquals("ERROR", r.get("status").getAsString());
            assertEquals("AUTH_REQUIRED", r.get("code").getAsString());
            assertTrue(Files.notExists(dir.resolve("reports")));
        }
    }

    @Test
    void anInvalidRequestGetsAValidationError() throws Exception {
        try (ServerApp app = started(); Client client = new Client(app.port())) {
            client.login();

            JsonObject r = client.call("GENERATE_REPORT", "{\"period\":\"MONTH\",\"format\":\"PDF\"}");

            assertEquals("ERROR", r.get("status").getAsString());
            assertEquals("VALIDATION", r.get("code").getAsString());
            assertTrue(Files.notExists(dir.resolve("reports")));
        }
    }
}