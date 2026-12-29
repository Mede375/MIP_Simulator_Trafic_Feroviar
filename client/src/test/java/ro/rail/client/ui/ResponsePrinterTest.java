package ro.rail.client.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;
import ro.rail.common.protocol.ErrorCode;
import ro.rail.common.protocol.Operation;
import ro.rail.common.protocol.Response;

/** Răspunsurile de mai jos au forma celor trimise de serverul real. */
class ResponsePrinterTest {

    private final ByteArrayOutputStream bytes = new ByteArrayOutputStream();
    private final ResponsePrinter printer = new ResponsePrinter(new PrintStream(bytes, true, StandardCharsets.UTF_8));

    private static JsonObject json(String text) {
        return JsonParser.parseString(text).getAsJsonObject();
    }

    private String print(Operation op, String data) {
        printer.show(op, Response.ok(1, json(data)));
        return bytes.toString(StandardCharsets.UTF_8);
    }

    private static final String RUN = """
            {"train":"IR1621","date":"2026-12-30","delay":10,"stops":[
              {"seq":1,"station":"BRV","plannedDeparture":"08:00","actualDeparture":"08:00","delay":0},
              {"seq":2,"station":"PLO","plannedArrival":"09:40","plannedDeparture":"09:43",
               "actualArrival":"09:50","actualDeparture":"09:53","delay":10},
              {"seq":3,"station":"BUC","plannedArrival":"10:30","actualArrival":"10:40","delay":10}]}""";

    @Test
    void loginAndLogoutAreOneLiners() {
        assertTrue(print(Operation.LOGIN, "{\"token\":\"t\",\"username\":\"admin\",\"role\":\"ADMIN\"}")
                .contains("[OK] Autentificat ca admin (ADMIN)."));
        assertTrue(print(Operation.LOGOUT, "{}").contains("[OK] Ați fost deconectat."));
    }

    @Test
    void stationsAreATableWithCapacity() {
        String text = print(Operation.LIST_STATIONS, """
                {"count":2,"stations":[
                  {"id":"BRV","name":"Brașov","platforms":4,"capacity":4},
                  {"id":"BUC","name":"București Nord","platforms":8,"capacity":8}]}""");

        assertTrue(text.contains("Gări (2):"), text);
        assertTrue(text.contains("Cod  Gară"), text);
        assertTrue(text.contains("BUC  București Nord"), text);
    }

    @Test
    void trainsShowDelaysAndStatusInRomanian() {
        String text = print(Operation.LIST_TRAINS, """
                {"date":"2026-12-30","count":2,"delayed":1,"trains":[
                  {"id":"IR1621","name":"Intercity","from":"BRV","to":"BUC","departure":"08:00","arrival":"10:30",
                   "stops":4,"delay":10,"maxDelay":10,"status":"DELAYED"},
                  {"id":"R2002","from":"BUC","to":"BRV","departure":"09:00","arrival":"12:10",
                   "stops":3,"delay":0,"maxDelay":0,"status":"ON_TIME"}]}""");

        assertTrue(text.contains("Circulația trenurilor la 2026-12-30: 2 trenuri, 1 cu întârziere."), text);
        assertTrue(text.contains("BRV -> BUC"), text);
        assertTrue(text.contains("+10 min"), text);
        assertTrue(text.contains("ÎNTÂRZIAT"), text);
        assertTrue(text.contains("la timp"), text);
        assertFalse(text.contains("ON_TIME"), text);
        assertFalse(text.contains("null"), text);
    }

    @Test
    void routeShowsPlannedAndActualTimes() {
        String text = print(Operation.GET_ROUTE, """
                {"train":"IR1621","name":"Intercity","circulatesToday":true,"stops":[
                  {"seq":1,"station":"BRV","stationName":"Brașov","platforms":4,"capacity":4,
                   "departure":"08:00","actualDeparture":"08:00","delay":0},
                  {"seq":2,"station":"BUC","stationName":"București Nord","platforms":8,"capacity":8,
                   "arrival":"10:30","actualArrival":"10:40","delay":10}]}""");

        assertTrue(text.contains("Traseul trenului IR1621 (Intercity):"), text);
        assertTrue(text.contains("BRV Brașov"), text);
        assertTrue(text.contains("Sosire efectivă"), text);
        assertTrue(text.contains("+10 min"), text);
    }

    @Test
    void aTrainThatDoesNotRunTodayIsSaidSo() {
        String text = print(Operation.GET_ROUTE, """
                {"train":"R2002","circulatesToday":false,"stops":[
                  {"seq":1,"station":"BUC","stationName":"București Nord","platforms":8,"capacity":8,
                   "departure":"09:00","delay":0}]}""");

        assertTrue(text.contains("nu circulă în ziua curentă"), text);
    }

    @Test
    void scheduleShowsDelayAtDestination() {
        String text = print(Operation.GET_SCHEDULE, RUN);

        assertTrue(text.contains("Orarul trenului IR1621 la 2026-12-30 - întârziere la destinație: +10 min"), text);
        assertTrue(text.contains("09:50"), text);
        assertTrue(text.contains("Sosire plan."), text);
    }

    @Test
    void anAddedDelayConfirmsAndShowsTheNewSchedule() {
        String data = RUN.substring(0, RUN.length() - 1)
                + ",\"event\":{\"seq\":2,\"station\":\"PLO\",\"minutes\":10,\"type\":\"MANUAL\"},\"conflicts\":[]}";

        String text = print(Operation.ADD_DELAY, data);

        assertTrue(text.contains("[OK] Întârziere de 10 min înregistrată pentru trenul IR1621 la gara PLO."), text);
        assertTrue(text.contains("Orarul trenului IR1621"), text);
        assertFalse(text.contains("ATENȚIE"), text);
    }

    @Test
    void conflictsCausedByADelayAreHighlighted() {
        String data = RUN.substring(0, RUN.length() - 1)
                + ",\"event\":{\"seq\":2,\"station\":\"PLO\",\"minutes\":10,\"type\":\"MANUAL\"},"
                + "\"conflicts\":[{\"station\":\"PLO\",\"train\":\"R2002\",\"date\":\"2026-12-30\",\"seq\":2,"
                + "\"wanted\":\"09:50\",\"granted\":\"09:52\",\"extraDelay\":2}]}";

        String text = print(Operation.ADD_DELAY, data);

        assertTrue(text.contains("ATENȚIE: întârzierea a provocat 1 conflict(e) de capacitate"), text);
        assertTrue(text.contains("R2002"), text);
        assertTrue(text.contains("2 min"), text);
    }

    @Test
    void conflictListsAreATableOrAnExplicitNone() {
        assertTrue(print(Operation.LIST_CONFLICTS, "{\"date\":\"2026-12-30\",\"count\":0,\"conflicts\":[]}")
                .contains("Niciun conflict de capacitate pe 2026-12-30."));

        String text = print(Operation.LIST_CONFLICTS, """
                {"date":"2026-12-30","count":1,"conflicts":[{"station":"PLO","train":"R2002","date":"2026-12-30",
                 "seq":2,"wanted":"09:50","granted":"09:52","extraDelay":2}]}""");

        assertTrue(text.contains("Conflicte de capacitate pe 2026-12-30 (1):"), text);
        assertTrue(text.contains("Ora acordată"), text);
    }

    @Test
    void occupancySummarisesThenListsTheTrains() {
        String text = print(Operation.GET_OCCUPANCY, """
                {"station":"PLO","name":"Ploiești Sud","capacity":5,"time":"09:50","occupied":2,"free":3,
                 "trains":[{"train":"IR1621","actualArrival":"09:50","actualDeparture":"09:53","delay":10,"present":true},
                           {"train":"R2002","actualArrival":"09:50","actualDeparture":"09:53","delay":0,"present":false}]}""");

        assertTrue(text.contains("Gara Ploiești Sud (PLO) la 09:50: 2 din 5 linii ocupate, 3 libere."), text);
        assertTrue(text.contains("da"), text);
        assertTrue(text.contains("nu"), text);
    }

    @Test
    void advanceDayAndUsersAndReports() {
        assertTrue(print(Operation.ADVANCE_DAY, "{\"date\":\"2026-12-31\",\"conflicts\":1}")
                .contains("[OK] Ziua simulării este acum 2026-12-31. Conflicte de capacitate în ziua nouă: 1."));
        String users = print(Operation.LIST_USERS, """
                {"count":1,"users":[{"id":1,"username":"admin","role":"ADMIN","active":true,"createdAt":"2026-12-29"}]}""");
        assertTrue(users.contains("Utilizatori (1):"), users);
        assertTrue(users.contains("admin"), users);
        assertTrue(print(Operation.GENERATE_REPORT, "{\"path\":\"reports/raport-2026-12-30.md\"}")
                .contains("[OK] Raport generat: reports/raport-2026-12-30.md"));
    }

    @Test
    void unknownShapesFallBackToReadableJson() {
        String text = print(Operation.CREATE_STATION, "{\"id\":\"SIN\",\"name\":\"Sinaia\",\"platforms\":3}");

        assertTrue(text.contains("[OK]"), text);
        assertTrue(text.contains("\"name\": \"Sinaia\""), text);
    }

    @Test
    void errorsShowTheMessageAndTheCode() {
        printer.show(Operation.ADD_DELAY, Response.error(1, ErrorCode.VALIDATION, "Trenul a plecat deja"));

        String text = bytes.toString(StandardCharsets.UTF_8);
        assertTrue(text.contains("[EROARE] Trenul a plecat deja (VALIDATION)"), text);
    }

    @Test
    void anExpiredSessionTellsYouToLogInAgainButAFailedLoginDoesNot() {
        printer.show(Operation.LIST_TRAINS, Response.error(1, ErrorCode.AUTH_REQUIRED, "Autentificați-vă mai întâi"));
        String afterExpiry = bytes.toString(StandardCharsets.UTF_8);
        assertTrue(afterExpiry.contains("autentificați-vă din nou"), afterExpiry);

        bytes.reset();
        printer.show(Operation.LOGIN, Response.error(2, ErrorCode.AUTH_REQUIRED, "Utilizator sau parolă greșită"));
        String afterLogin = bytes.toString(StandardCharsets.UTF_8);
        assertTrue(afterLogin.contains("Utilizator sau parolă greșită"), afterLogin);
        assertFalse(afterLogin.contains("din nou"), afterLogin);
    }

    @Test
    void emptyDataDoesNotBreakAnything() {
        for (Operation op : Operation.values()) {
            printer.success(op, new JsonObject());
        }

        assertFalse(bytes.toString(StandardCharsets.UTF_8).isEmpty());
    }

    @Test
    void anOkResponseWithoutDataIsHandled() {
        printer.show(Operation.LOGOUT, Response.ok(1, null));

        assertTrue(bytes.toString(StandardCharsets.UTF_8).contains("[OK]"));
    }

    @Test
    void plainTextHelpersPrintAsGiven() {
        printer.error("Conexiune pierdută");
        printer.info("Anulat.");

        String text = bytes.toString(StandardCharsets.UTF_8);
        assertTrue(text.contains("[EROARE] Conexiune pierdută"), text);
        assertEquals(1, text.split("Anulat.", -1).length - 1);
    }
}