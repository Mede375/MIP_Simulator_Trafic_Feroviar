package ro.rail.client.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.junit.jupiter.api.Test;
import ro.rail.client.net.FakeServer;
import ro.rail.client.net.ServerConnection;
import ro.rail.common.protocol.ErrorCode;
import ro.rail.common.protocol.Operation;
import ro.rail.common.protocol.Request;
import ro.rail.common.protocol.Response;

class MenuControllerTest {

    private static JsonObject json(String text) {
        return JsonParser.parseString(text).getAsJsonObject();
    }

    private static final JsonObject STATIONS = json("""
            {"count":2,"stations":[
              {"id":"BRV","name":"Brașov","platforms":4,"capacity":4},
              {"id":"BUC","name":"București Nord","platforms":8,"capacity":8}]}""");

    private static final JsonObject TRAINS = json("""
            {"date":"2026-12-30","count":2,"delayed":1,"trains":[
              {"id":"IR1621","name":"Intercity","from":"BRV","to":"BUC","departure":"08:00","arrival":"10:30",
               "stops":4,"delay":10,"maxDelay":10,"status":"DELAYED"},
              {"id":"R2002","from":"BUC","to":"BRV","departure":"09:00","arrival":"12:10",
               "stops":3,"delay":0,"maxDelay":0,"status":"ON_TIME"}]}""");

    private static final String ADMIN_PERMISSIONS =
            "[\"VIEW_NETWORK\",\"ENTER_DELAY\",\"EDIT_NETWORK\",\"MANAGE_USERS\",\"GENERATE_REPORTS\"]";
    private static final String VIEWER_PERMISSIONS = "[\"VIEW_NETWORK\",\"GENERATE_REPORTS\"]";

    /** Serverul fals: parola „Parola#123” e bună pentru admin și vizitator, orice altceva e greșit. */
    private static FakeServer.Behavior server() {
        return (Request request, ro.rail.common.protocol.MessageIO io, java.net.Socket socket) -> {
            JsonObject p = request.params();
            Response r = switch (request.op()) {
                case LOGIN -> {
                    String user = p.has("username") ? p.get("username").getAsString() : "";
                    if (!"Parola#123".equals(p.get("password").getAsString())) {
                        yield Response.error(request.id(), ErrorCode.AUTH_REQUIRED, "Utilizator sau parolă greșită");
                    }
                    boolean admin = user.equals("admin");
                    yield Response.ok(request.id(), json("{\"token\":\"t-" + user + "\",\"username\":\"" + user
                            + "\",\"role\":\"" + (admin ? "ADMIN" : "VIEWER") + "\",\"permissions\":"
                            + (admin ? ADMIN_PERMISSIONS : VIEWER_PERMISSIONS) + "}"));
                }
                case LOGOUT -> Response.ok(request.id(), new JsonObject());
                case LIST_STATIONS -> Response.ok(request.id(), STATIONS);
                case LIST_TRAINS -> Response.ok(request.id(), TRAINS);
                case ADD_DELAY -> Response.ok(request.id(), json("""
                        {"train":"IR1621","date":"2026-12-30","delay":10,"stops":[
                          {"seq":1,"station":"BUC","plannedArrival":"10:30","actualArrival":"10:40","delay":10}],
                         "event":{"seq":1,"station":"BUC","minutes":10,"type":"MANUAL"},"conflicts":[]}"""));
                case GET_OCCUPANCY -> Response.ok(request.id(), json("""
                        {"station":"BUC","name":"București Nord","capacity":8,"time":"09:50","occupied":0,"free":8,
                         "trains":[]}"""));
                case LIST_CONFLICTS -> Response.ok(request.id(),
                        json("{\"date\":\"2026-12-30\",\"count\":0,\"conflicts\":[]}"));
                case ADVANCE_DAY -> Response.ok(request.id(), json("{\"date\":\"2026-12-31\",\"conflicts\":0}"));
                case GENERATE_REPORT -> Response.error(request.id(), ErrorCode.INTERNAL_ERROR,
                        "Operația GENERATE_REPORT nu este disponibilă");
                default -> Response.ok(request.id(), new JsonObject());
            };
            io.send(r);
            return true;
        };
    }

    private record Result(int exitCode, String output, List<Request> requests) {
        List<Operation> operations() {
            return requests.stream().map(Request::op).toList();
        }

        Request last(Operation op) {
            return requests.stream().filter(r -> r.op() == op).reduce((a, b) -> b).orElseThrow();
        }

        boolean sent(Operation op) {
            return operations().contains(op);
        }
    }

    private static Result run(FakeServer.Behavior behavior, String... lines) throws Exception {
        try (FakeServer fake = new FakeServer(behavior);
             ServerConnection connection = ServerConnection.connect("127.0.0.1", fake.port(), 2_000, 2_000)) {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            PrintStream out = new PrintStream(bytes, true, StandardCharsets.UTF_8);
            BufferedReader in = new BufferedReader(new StringReader(String.join("\n", lines) + "\n"));
            int code = new MenuController(connection, in, out).run();
            return new Result(code, bytes.toString(StandardCharsets.UTF_8), fake.received());
        }
    }

    private static Result admin(String... lines) throws Exception {
        String[] all = new String[lines.length + 3];
        all[0] = "1";
        all[1] = "admin";
        all[2] = "Parola#123";
        System.arraycopy(lines, 0, all, 3, lines.length);
        return run(server(), all);
    }

    // ---- meniul și autentificarea ------------------------------------------------------------------

    @Test
    void beforeLoginOnlyLoginTheCommandLineAndExitAreOffered() throws Exception {
        Result r = run(server(), "0");

        assertEquals(0, r.exitCode());
        assertTrue(r.output().contains("neautentificat"), r.output());
        assertTrue(r.output().contains("  1. Autentificare"), r.output());
        assertTrue(r.output().contains(" 12. Linie de comandă"), r.output());
        assertTrue(r.output().contains("  0. Ieșire"), r.output());
        assertFalse(r.output().contains("Gări"), r.output());
        assertFalse(r.output().contains("Deconectare"), r.output());
    }

    @Test
    void loggingInShowsTheUserAndTheFullMenuForAnAdmin() throws Exception {
        Result r = admin("0");

        assertTrue(r.output().contains("[OK] Autentificat ca admin (ADMIN)."), r.output());
        assertTrue(r.output().contains("admin (ADMIN)"), r.output());
        for (String label : List.of("Gări", "Trenuri", "Traseul unui tren", "Orarul unui tren", "Ocuparea unei gări",
                "Conflicte de capacitate", "Înregistrează o întârziere", "Trece la ziua următoare", "Utilizatori",
                "Raport", "Deconectare")) {
            assertTrue(r.output().contains(label), label + "\n" + r.output());
        }
        String afterLogin = r.output().substring(r.output().indexOf("admin (ADMIN)"));
        assertFalse(afterLogin.contains("Autentificare"), afterLogin);
        assertEquals("admin", r.requests().get(0).params().get("username").getAsString());
    }

    @Test
    void aViewerDoesNotSeeTheOptionsHeCannotUse() throws Exception {
        Result r = run(server(), "1", "vizitator", "Parola#123", "0");

        String afterLogin = r.output().substring(r.output().indexOf("vizitator (VIEWER)"));
        assertTrue(afterLogin.contains("Trenuri"), afterLogin);
        assertTrue(afterLogin.contains("Raport"), afterLogin);
        assertFalse(afterLogin.contains("Înregistrează o întârziere"), afterLogin);
        assertFalse(afterLogin.contains("Trece la ziua următoare"), afterLogin);
        assertFalse(afterLogin.contains("Utilizatori"), afterLogin);
    }

    @Test
    void aWrongPasswordIsExplainedAndTheMenuStaysUnauthenticated() throws Exception {
        Result r = run(server(), "1", "admin", "gresita", "0");

        assertTrue(r.output().contains("[EROARE] Utilizator sau parolă greșită (AUTH_REQUIRED)"), r.output());
        assertTrue(r.output().lastIndexOf("neautentificat") > r.output().indexOf("[EROARE]"), r.output());
    }

    @Test
    void optionsThatNeedALoginAreRefusedBeforeLogin() throws Exception {
        Result r = run(server(), "2", "0");

        assertTrue(r.output().contains("Autentificați-vă mai întâi"), r.output());
        assertFalse(r.sent(Operation.LIST_STATIONS));
    }

    @Test
    void unknownOptionsAreExplained() throws Exception {
        Result r = admin("abc", "", "99", "8x", "0");

        assertTrue(r.output().contains("Opțiune necunoscută: \"abc\""), r.output());
        assertTrue(r.output().contains("Alegeți o opțiune din meniu"), r.output());
        assertTrue(r.output().contains("Opțiunea 99 nu este disponibilă."), r.output());
        assertTrue(r.output().contains("Opțiune necunoscută: \"8x\""), r.output());
    }

    @Test
    void anOptionTheViewerLacksIsRefusedEvenIfTyped() throws Exception {
        Result r = run(server(), "1", "vizitator", "Parola#123", "8", "0");

        assertTrue(r.output().contains("Opțiunea 8 nu este disponibilă."), r.output());
        assertFalse(r.sent(Operation.ADD_DELAY));
    }

    @Test
    void logoutReturnsToTheUnauthenticatedMenu() throws Exception {
        Result r = admin("13", "0");

        assertTrue(r.output().contains("[OK] Ați fost deconectat."), r.output());
        assertTrue(r.output().lastIndexOf("neautentificat") > r.output().indexOf("Ați fost deconectat"), r.output());
        assertTrue(r.sent(Operation.LOGOUT));
    }

    @Test
    void endOfInputEndsTheMenuNormally() throws Exception {
        Result r = run(server());

        assertEquals(0, r.exitCode());
    }

    // ---- consultare --------------------------------------------------------------------------------

    @Test
    void stationsAndTrainsAreShownAsTables() throws Exception {
        Result r = admin("2", "3", "0");

        assertTrue(r.output().contains("Gări (2):"), r.output());
        assertTrue(r.output().contains("București Nord"), r.output());
        assertTrue(r.output().contains("ÎNTÂRZIAT"), r.output());
        assertTrue(r.output().contains("+10 min"), r.output());
    }

    @Test
    void occupancyAsksForTheStationByNumberAndAnOptionalTime() throws Exception {
        Result r = admin("6", "2", "", "6", "BRV", "09:50", "0");

        assertEquals("BUC", r.requests().stream().filter(q -> q.op() == Operation.GET_OCCUPANCY)
                .findFirst().orElseThrow().params().get("station").getAsString());
        assertFalse(r.requests().stream().filter(q -> q.op() == Operation.GET_OCCUPANCY)
                .findFirst().orElseThrow().params().has("time"));
        JsonObject second = r.last(Operation.GET_OCCUPANCY).params();
        assertEquals("BRV", second.get("station").getAsString());
        assertEquals("09:50", second.get("time").getAsString());
        assertTrue(r.output().contains("din 8 linii ocupate"), r.output());
    }

    @Test
    void conflictsWithoutFiltersAndWithFilters() throws Exception {
        Result r = admin("7", "", "", "", "7", "2026-12-30", "1", "2", "0");

        List<Request> conflicts = r.requests().stream().filter(q -> q.op() == Operation.LIST_CONFLICTS).toList();
        assertTrue(conflicts.get(0).params().isEmpty());
        assertEquals("2026-12-30", conflicts.get(1).params().get("date").getAsString());
        assertEquals("BRV", conflicts.get(1).params().get("station").getAsString());
        assertEquals("R2002", conflicts.get(1).params().get("train").getAsString());
        assertTrue(r.output().contains("Niciun conflict de capacitate pe 2026-12-30."), r.output());
    }

    @Test
    void anInvalidDateIsRejectedLocally() throws Exception {
        Result r = admin("7", "29.12.2026", "", "", "0");

        assertTrue(r.output().contains("Data trebuie să aibă forma AAAA-LL-ZZ"), r.output());
        assertFalse(r.sent(Operation.LIST_CONFLICTS));
    }

    // ---- întârziere, ziua următoare, raport -------------------------------------------------------

    @Test
    void aDelayIsEnteredByPickingTrainAndStationFromTheLists() throws Exception {
        Result r = admin("8", "1", "2", "10", "0");

        JsonObject p = r.last(Operation.ADD_DELAY).params();
        assertEquals("IR1621", p.get("train").getAsString());
        assertEquals("BUC", p.get("station").getAsString());
        assertEquals(10, p.get("minutes").getAsInt());
        assertTrue(r.output().contains("[OK] Întârziere de 10 min înregistrată"), r.output());
    }

    @Test
    void typingACodeInsteadOfANumberWorksToo() throws Exception {
        Result r = admin("8", "R2002", "BRV", "5", "0");

        JsonObject p = r.last(Operation.ADD_DELAY).params();
        assertEquals("R2002", p.get("train").getAsString());
        assertEquals("BRV", p.get("station").getAsString());
    }

    @Test
    void invalidMinutesAreRejectedBeforeReachingTheServer() throws Exception {
        Result r = admin("8", "1", "1", "zece", "8", "1", "1", "0", "8", "1", "1", "-5", "0");

        assertFalse(r.sent(Operation.ADD_DELAY));
        assertTrue(r.output().contains("Minutele trebuie să fie un număr întreg"), r.output());
        assertTrue(r.output().contains("Întârzierea trebuie să fie de cel puțin 1 minut"), r.output());
    }

    @Test
    void pressingEnterCancelsTheDelay() throws Exception {
        Result r = admin("8", "", "0");

        assertFalse(r.sent(Operation.ADD_DELAY));
        assertEquals(0, r.exitCode());
    }

    @Test
    void advancingTheDayAsksForConfirmation() throws Exception {
        Result no = admin("9", "nu", "0");
        assertFalse(no.sent(Operation.ADVANCE_DAY));
        assertTrue(no.output().contains("Anulat."), no.output());

        Result yes = admin("9", "da", "0");
        assertTrue(yes.sent(Operation.ADVANCE_DAY));
        assertTrue(yes.output().contains("Ziua simulării este acum 2026-12-31"), yes.output());
    }

    @Test
    void theReportMenuSendsPeriodAndFormat() throws Exception {
        Result r = admin("11", "2", "2", "0");

        JsonObject p = r.last(Operation.GENERATE_REPORT).params();
        assertEquals("WEEK", p.get("period").getAsString());
        assertEquals("PDF", p.get("format").getAsString());
        assertTrue(r.output().contains("[EROARE] Operația GENERATE_REPORT nu este disponibilă (INTERNAL_ERROR)"),
                r.output());
    }

    @Test
    void anInvalidReportChoiceSendsNothing() throws Exception {
        Result r = admin("11", "7", "11", "1", "9", "0");

        assertFalse(r.sent(Operation.GENERATE_REPORT));
        assertTrue(r.output().contains("Alegeți 1 sau 2."), r.output());
    }

    // ---- linia de comandă și deconectarea ----------------------------------------------------------

    @Test
    void theCommandLineModeRunsCommandsAndReturnsToTheMenu() throws Exception {
        Result r = admin("12", "stations", "zboara", "help", "menu", "0");

        assertTrue(r.sent(Operation.LIST_STATIONS));
        assertTrue(r.output().contains("Comandă necunoscută"), r.output());
        assertTrue(r.output().contains("Comenzi:"), r.output());
        assertTrue(r.output().contains("cmd> "), r.output());
        assertEquals(0, r.exitCode());
    }

    @Test
    void exitInTheCommandLineGoesBackToTheMenuNotOutOfTheClient() throws Exception {
        Result r = admin("12", "exit", "2", "0");

        assertTrue(r.sent(Operation.LIST_STATIONS));
    }

    @Test
    void theServerDisconnectingEndsTheClientWithAClearMessage() throws Exception {
        FakeServer.Behavior dropAfterLogin = (request, io, socket) -> {
            if (request.op() == Operation.LOGIN) {
                return server().handle(request, io, socket);
            }
            return false;
        };

        Result r = run(dropAfterLogin, "1", "admin", "Parola#123", "2", "3");

        assertEquals(1, r.exitCode());
        assertTrue(r.output().contains("[EROARE]"), r.output());
        assertTrue(r.output().contains("Conexiunea cu serverul s-a închis"), r.output());
    }

    @Test
    void serverErrorsAreShownAndTheMenuContinues() throws Exception {
        FakeServer.Behavior forbidden = (request, io, socket) -> {
            if (request.op() == Operation.LOGIN) {
                return server().handle(request, io, socket);
            }
            io.send(Response.error(request.id(), ErrorCode.FORBIDDEN, "Nu aveți dreptul"));
            return true;
        };

        Result r = run(forbidden, "1", "admin", "Parola#123", "2", "0");

        assertEquals(0, r.exitCode());
        assertTrue(r.output().contains("[EROARE] Nu aveți dreptul (FORBIDDEN)"), r.output());
    }
}