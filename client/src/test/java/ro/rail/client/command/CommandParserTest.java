package ro.rail.client.command;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;
import ro.rail.client.command.ParsedCommand.Kind;
import ro.rail.common.protocol.Operation;

class CommandParserTest {

    private static ParsedCommand parse(String line) throws CommandSyntaxException {
        return CommandParser.parse(line).orElseThrow();
    }

    private static JsonObject json(String text) {
        return JsonParser.parseString(text).getAsJsonObject();
    }

    private static String error(String line) {
        return assertThrows(CommandSyntaxException.class, () -> CommandParser.parse(line)).getMessage();
    }

    @Test
    void blankLinesAreIgnored() throws Exception {
        assertTrue(CommandParser.parse("").isEmpty());
        assertTrue(CommandParser.parse("   \t ").isEmpty());
        assertTrue(CommandParser.parse(null).isEmpty());
    }

    @Test
    void loginTakesUserAndPassword() throws Exception {
        ParsedCommand c = parse("login admin Admin#2026");

        assertEquals(Kind.REQUEST, c.kind());
        assertEquals(Operation.LOGIN, c.operation());
        assertEquals(json("{\"username\":\"admin\",\"password\":\"Admin#2026\"}"), c.params());
    }

    @Test
    void quotesKeepSpacesInOneArgument() throws Exception {
        ParsedCommand c = parse("login admin \"parola cu spatii\"");

        assertEquals("parola cu spatii", c.params().get("password").getAsString());
        assertEquals("a \"b\" c", parse("login u \"a \\\"b\\\" c\"").params().get("password").getAsString());
    }

    @Test
    void anUnclosedQuoteIsRejected() {
        assertTrue(error("login admin \"parola").contains("Ghilimelele"));
    }

    @Test
    void commandNamesIgnoreCaseAndSurroundingSpaces() throws Exception {
        assertEquals(Operation.LIST_STATIONS, parse("  STATIONS  ").operation());
        assertEquals(Operation.LIST_STATIONS, parse("Gari").operation());
        assertEquals(Operation.LIST_STATIONS, parse("gări").operation());
    }

    @Test
    void simpleCommandsMapToTheirOperations() throws Exception {
        assertEquals(Operation.LOGOUT, parse("logout").operation());
        assertEquals(Operation.LIST_TRAINS, parse("trains").operation());
        assertEquals(Operation.LIST_TRAINS, parse("trenuri").operation());
        assertEquals(Operation.ADVANCE_DAY, parse("advance-day").operation());
        assertEquals(Operation.LIST_USERS, parse("users").operation());
        assertTrue(parse("logout").params().isEmpty());
    }

    @Test
    void commandsWithAnIdentifier() throws Exception {
        assertEquals(json("{\"id\":\"BUC\"}"), parse("station BUC").params());
        assertEquals(Operation.GET_STATION, parse("station BUC").operation());
        assertEquals(json("{\"id\":\"IR1621\"}"), parse("train IR1621").params());
        assertEquals(Operation.GET_TRAIN, parse("tren IR1621").operation());
        assertEquals(Operation.GET_ROUTE, parse("route IR1621").operation());
        assertEquals(json("{\"train\":\"IR1621\"}"), parse("route IR1621").params());
        assertEquals(Operation.GET_SCHEDULE, parse("schedule IR1621").operation());
        assertEquals(json("{\"train\":\"IR1621\"}"), parse("orar IR1621").params());
    }

    @Test
    void anIdentifierMustLookLikeOne() {
        assertTrue(error("station B/UC").contains("nu este valid"));
        assertTrue(error("train " + "A".repeat(33)).contains("nu este valid"));
        assertTrue(error("station \"două cuvinte\"").contains("nu este valid"));
    }

    @Test
    void delayHasTrainStationAndPositiveMinutes() throws Exception {
        ParsedCommand c = parse("delay IR1621 PLO 12");

        assertEquals(Operation.ADD_DELAY, c.operation());
        assertEquals(json("{\"train\":\"IR1621\",\"station\":\"PLO\",\"minutes\":12}"), c.params());
        assertEquals(Operation.ADD_DELAY, parse("intarziere IR1621 PLO 5").operation());
    }

    @Test
    void invalidDelaysAreRejectedBeforeReachingTheServer() {
        assertTrue(error("delay IR1621 PLO zece").contains("număr întreg"));
        assertTrue(error("delay IR1621 PLO 0").contains("cel puțin 1 minut"));
        assertTrue(error("delay IR1621 PLO -5").contains("cel puțin 1 minut"));
        assertTrue(error("delay IR1621 PLO 1.5").contains("număr întreg"));
        assertTrue(error("delay IR1621 PLO 99999999999").contains("număr întreg"));
        assertTrue(error("delay IR1621 PLO").contains("delay TREN GARĂ MINUTE"));
        assertTrue(error("delay IR1621 PLO 5 6").contains("Prea multe"));
    }

    @Test
    void conflictsTakesOptionalFilters() throws Exception {
        assertTrue(parse("conflicts").params().isEmpty());
        assertEquals(json("{\"date\":\"2026-12-29\",\"station\":\"PLO\",\"train\":\"IR1621\"}"),
                parse("conflicts date=2026-12-29 station=PLO train=IR1621").params());
        assertEquals(json("{\"train\":\"R2002\"}"), parse("conflicte tren=R2002").params());
        assertEquals(Operation.LIST_CONFLICTS, parse("conflicte").operation());
    }

    @Test
    void badConflictFiltersAreRejected() {
        assertTrue(error("conflicts PLO").contains("Argument nevalid"));
        assertTrue(error("conflicts station=").contains("Argument nevalid"));
        assertTrue(error("conflicts color=red").contains("Filtre posibile"));
        assertTrue(error("conflicts date=29.12.2026").contains("AAAA-LL-ZZ"));
        assertTrue(error("conflicts date=2026-02-30").contains("AAAA-LL-ZZ"));
        assertTrue(error("conflicts train=A train=B").contains("o singură dată"));
    }

    @Test
    void occupancyHasAStationAndAnOptionalTime() throws Exception {
        assertEquals(json("{\"station\":\"BUC\"}"), parse("occupancy BUC").params());
        assertEquals(json("{\"station\":\"BUC\",\"time\":\"09:30\"}"), parse("ocupare BUC 09:30").params());
        assertEquals("9:05", parse("occupancy BUC 9:05").params().get("time").getAsString());
        assertEquals(Operation.GET_OCCUPANCY, parse("occupancy BUC").operation());
    }

    @Test
    void badTimesAreRejected() {
        assertTrue(error("occupancy BUC 25:00").contains("HH:MM"));
        assertTrue(error("occupancy BUC 10:60").contains("HH:MM"));
        assertTrue(error("occupancy BUC zece").contains("HH:MM"));
        assertTrue(error("occupancy").contains("Lipsesc argumente"));
    }

    @Test
    void wrongArgumentCountsAreExplained() {
        assertTrue(error("stations x").contains("nu are argumente"));
        assertTrue(error("logout now").contains("nu are argumente"));
        assertTrue(error("login admin").contains("login UTILIZATOR PAROLĂ"));
        assertTrue(error("login a b c").contains("Prea multe"));
        assertTrue(error("station").contains("station ID"));
        assertTrue(error("exit now").contains("nu are argumente"));
    }

    @Test
    void unknownCommandsPointToHelp() {
        String message = error("zboara BUC");

        assertTrue(message.contains("zboara"));
        assertTrue(message.contains("help"));
    }

    @Test
    void helpAndExitAreLocalCommands() throws Exception {
        assertEquals(Kind.HELP, parse("help").kind());
        assertEquals(null, parse("help").topic());
        assertEquals("login", parse("help LOGIN").topic());
        assertEquals(Kind.HELP, parse("?").kind());
        assertEquals(Kind.EXIT, parse("exit").kind());
        assertEquals(Kind.EXIT, parse("quit").kind());
        assertEquals(Kind.EXIT, parse("iesire").kind());
        assertFalse(CommandParser.HELP.isBlank());
    }

    @Test
    void rawSendsAnyOperationWithJsonParameters() throws Exception {
        ParsedCommand c = parse("raw create_station {\"id\":\"SIN\",\"name\":\"Sinaia\",\"platforms\":3}");

        assertEquals(Operation.CREATE_STATION, c.operation());
        assertEquals(json("{\"id\":\"SIN\",\"name\":\"Sinaia\",\"platforms\":3}"), c.params());
        assertTrue(parse("raw LIST_STATIONS").params().isEmpty());
        assertEquals(json("{\"a\":\"b c\"}"), parse("raw LIST_STATIONS {\"a\": \"b c\"}").params());
    }

    @Test
    void rawRejectsBadOperationsAndBadJson() {
        assertTrue(error("raw").contains("Lipsesc argumente"));
        assertTrue(error("raw ZBOARA").contains("Operație necunoscută"));
        assertTrue(error("raw LIST_STATIONS {nu e json").contains("JSON valid"));
        assertTrue(error("raw LIST_STATIONS [1,2]").contains("obiect JSON"));
        assertTrue(error("raw LIST_STATIONS 42").contains("obiect JSON"));
    }
}