package ro.rail.common.protocol;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;

/** Utilitare JSON comune pentru protocol. Rezultatul {@link #write} este compact, pe o singură linie. */
final class Json {

    private static final Gson GSON = new GsonBuilder().disableHtmlEscaping().create();

    private Json() {
    }

    static String write(JsonElement element) {
        return GSON.toJson(element);
    }

    /** @throws ProtocolException (BAD_REQUEST) dacă textul nu este JSON valid */
    static JsonElement parse(String line) {
        try {
            return JsonParser.parseString(line);
        } catch (JsonParseException e) {
            throw new ProtocolException("JSON invalid: " + shorten(e.getMessage()));
        }
    }

    private static String shorten(String message) {
        if (message == null) {
            return "";
        }
        return message.length() <= 200 ? message : message.substring(0, 200) + "...";
    }
}