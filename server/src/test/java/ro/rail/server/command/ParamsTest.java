package ro.rail.server.command;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.google.gson.JsonObject;
import org.junit.jupiter.api.Test;
import ro.rail.common.protocol.ErrorCode;

class ParamsTest {

    @Test
    void requireStringReturnsTheValueUnchanged() {
        JsonObject p = new JsonObject();
        p.addProperty("password", " are spații ");

        assertEquals(" are spații ", Params.requireString(p, "password"));
    }

    @Test
    void missingBlankNullOrNonTextFieldsAreValidationErrors() {
        JsonObject p = new JsonObject();
        p.addProperty("gol", "   ");
        p.add("nul", com.google.gson.JsonNull.INSTANCE);
        p.addProperty("numar", 5);
        p.add("obiect", new JsonObject());

        for (String name : new String[] {"lipsa", "gol", "nul", "numar", "obiect"}) {
            CommandException e = assertThrows(CommandException.class, () -> Params.requireString(p, name), name);
            assertEquals(ErrorCode.VALIDATION, e.code());
        }
    }

    @Test
    void optStringReturnsNullWhenAbsentButStillChecksTheType() {
        JsonObject p = new JsonObject();
        p.addProperty("numar", 5);
        p.addProperty("nume", "Brașov");

        assertNull(Params.optString(p, "lipsa"));
        assertEquals("Brașov", Params.optString(p, "nume"));
        assertEquals(ErrorCode.VALIDATION,
                assertThrows(CommandException.class, () -> Params.optString(p, "numar")).code());
    }
}