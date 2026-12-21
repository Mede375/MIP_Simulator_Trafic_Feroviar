package ro.rail.common.protocol;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonObject;
import org.junit.jupiter.api.Test;

class ResponseTest {

    @Test
    void okResponseRoundTripCarriesTheRequestId() {
        JsonObject data = new JsonObject();
        data.addProperty("token", "abc");
        Response r = Response.ok(7, data);

        Response parsed = Response.fromJson(r.toJson());

        assertEquals(r, parsed);
        assertTrue(parsed.isOk());
        assertEquals(7, parsed.id());
        assertEquals("abc", parsed.data().get("token").getAsString());
        assertNull(parsed.code());
    }

    @Test
    void okWithoutDataHasAnEmptyObject() {
        Response r = Response.ok(1, null);

        assertTrue(r.data().isEmpty());
        assertEquals("{\"id\":1,\"status\":\"OK\",\"data\":{}}", r.toJson());
    }

    @Test
    void errorResponseRoundTrip() {
        Response r = Response.error(8, ErrorCode.DAY_OVERFLOW, "Sosirea ar depăși 23:59");

        Response parsed = Response.fromJson(r.toJson());

        assertEquals(r, parsed);
        assertFalse(parsed.isOk());
        assertEquals(ErrorCode.DAY_OVERFLOW, parsed.code());
        assertEquals("Sosirea ar depăși 23:59", parsed.message());
    }

    @Test
    void parsesTheErrorExampleFromTheDesignDocument() {
        Response r = Response.fromJson(
                "{\"id\":8,\"status\":\"ERROR\",\"code\":\"DAY_OVERFLOW\",\"message\":\"Sosirea ar depăși 23:59\"}");

        assertEquals(8, r.id());
        assertEquals(ErrorCode.DAY_OVERFLOW, r.code());
    }

    @Test
    void errorRequiresACode() {
        assertThrows(NullPointerException.class, () -> Response.error(1, null, "x"));
        assertThrows(ProtocolException.class,
                () -> Response.fromJson("{\"id\":1,\"status\":\"ERROR\",\"message\":\"x\"}"));
        assertThrows(ProtocolException.class,
                () -> Response.fromJson("{\"id\":1,\"status\":\"ERROR\",\"code\":\"NOPE\"}"));
    }

    @Test
    void malformedResponsesAreRejected() {
        assertThrows(ProtocolException.class, () -> Response.fromJson("nu json {"));
        assertThrows(ProtocolException.class, () -> Response.fromJson("[]"));
        assertThrows(ProtocolException.class, () -> Response.fromJson("{\"status\":\"OK\"}"));
        assertThrows(ProtocolException.class, () -> Response.fromJson("{\"id\":1,\"status\":\"MAYBE\"}"));
    }
}