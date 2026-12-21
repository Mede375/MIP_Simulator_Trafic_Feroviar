package ro.rail.common.protocol;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonObject;
import org.junit.jupiter.api.Test;

class RequestTest {

    @Test
    void roundTripKeepsAllFields() {
        JsonObject params = new JsonObject();
        params.addProperty("train", "IR1621");
        params.addProperty("minutes", 15);
        Request request = new Request(7, Operation.ADD_DELAY, "tok-123", params);

        Request parsed = Request.fromJson(request.toJson());

        assertEquals(request, parsed);
        assertEquals("IR1621", parsed.params().get("train").getAsString());
        assertEquals(15, parsed.params().get("minutes").getAsInt());
    }

    @Test
    void serializedFormIsASingleLineWithoutNewlines() {
        JsonObject params = new JsonObject();
        params.addProperty("note", "linie1\nlinie2");
        String json = new Request(1, Operation.LOGIN, null, params).toJson();

        assertFalse(json.contains("\n"));
        assertEquals("linie1\nlinie2", Request.fromJson(json).params().get("note").getAsString());
    }

    @Test
    void parsesTheExampleFromTheDesignDocument() {
        Request r = Request.fromJson(
                "{\"id\":7,\"op\":\"ADD_DELAY\",\"token\":\"abc\",\"params\":{\"train\":\"IR1621\",\"station\":\"BRV\",\"minutes\":15}}");

        assertEquals(7, r.id());
        assertEquals(Operation.ADD_DELAY, r.op());
        assertEquals("abc", r.token());
        assertEquals("BRV", r.params().get("station").getAsString());
    }

    @Test
    void tokenAndParamsAreOptional() {
        Request r = Request.fromJson("{\"id\":1,\"op\":\"LIST_STATIONS\"}");

        assertNull(r.token());
        assertTrue(r.params().isEmpty());
    }

    @Test
    void unicodeSurvivesTheRoundTrip() {
        JsonObject params = new JsonObject();
        params.addProperty("name", "Brașov <Gară> & Co");
        Request r = Request.fromJson(new Request(2, Operation.CREATE_STATION, "t", params).toJson());

        assertEquals("Brașov <Gară> & Co", r.params().get("name").getAsString());
    }

    @Test
    void invalidJsonIsBadRequest() {
        ProtocolException e = assertThrows(ProtocolException.class, () -> Request.fromJson("{ nu e json"));
        assertEquals(ErrorCode.BAD_REQUEST, e.code());
        assertFalse(e.closeConnection());
    }

    @Test
    void nonObjectIsBadRequest() {
        assertThrows(ProtocolException.class, () -> Request.fromJson("[1,2,3]"));
        assertThrows(ProtocolException.class, () -> Request.fromJson("42"));
        assertThrows(ProtocolException.class, () -> Request.fromJson(""));
    }

    @Test
    void missingOrBadIdIsBadRequest() {
        assertThrows(ProtocolException.class, () -> Request.fromJson("{\"op\":\"LOGIN\"}"));
        assertThrows(ProtocolException.class, () -> Request.fromJson("{\"id\":\"1\",\"op\":\"LOGIN\"}"));
        assertThrows(ProtocolException.class, () -> Request.fromJson("{\"id\":1.5,\"op\":\"LOGIN\"}"));
    }

    @Test
    void unknownOrMissingOperationIsBadRequestAndKeepsTheId() {
        ProtocolException unknown = assertThrows(ProtocolException.class,
                () -> Request.fromJson("{\"id\":9,\"op\":\"FLY\"}"));
        assertEquals(9, unknown.requestId());
        assertTrue(unknown.getMessage().contains("FLY"));

        ProtocolException missing = assertThrows(ProtocolException.class, () -> Request.fromJson("{\"id\":10}"));
        assertEquals(10, missing.requestId());
    }

    @Test
    void wrongTypesForTokenAndParamsAreBadRequest() {
        assertThrows(ProtocolException.class,
                () -> Request.fromJson("{\"id\":1,\"op\":\"LOGIN\",\"token\":5}"));
        assertThrows(ProtocolException.class,
                () -> Request.fromJson("{\"id\":1,\"op\":\"LOGIN\",\"params\":[1]}"));
    }
}