package ro.rail.common.protocol;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import java.math.BigDecimal;
import java.util.Objects;

/**
 * Răspuns server → client. Poartă id-ul cererii căreia îi răspunde.
 * <pre>
 * {"id":7,"status":"OK","data":{...}}
 * {"id":8,"status":"ERROR","code":"DAY_OVERFLOW","message":"Sosirea ar depăși 23:59"}
 * </pre>
 */
public record Response(long id, Status status, ErrorCode code, String message, JsonObject data) {

    public enum Status { OK, ERROR }

    public Response {
        Objects.requireNonNull(status, "status");
        if (status == Status.ERROR) {
            Objects.requireNonNull(code, "code");
            message = message == null ? "" : message;
        } else {
            code = null;
            message = null;
            data = data == null ? new JsonObject() : data;
        }
    }

    public static Response ok(long id, JsonObject data) {
        return new Response(id, Status.OK, null, null, data);
    }

    public static Response error(long id, ErrorCode code, String message) {
        return new Response(id, Status.ERROR, code, message, null);
    }

    public boolean isOk() {
        return status == Status.OK;
    }

    public String toJson() {
        JsonObject o = new JsonObject();
        o.addProperty("id", id);
        o.addProperty("status", status.name());
        if (status == Status.OK) {
            o.add("data", data);
        } else {
            o.addProperty("code", code.name());
            o.addProperty("message", message);
        }
        return Json.write(o);
    }

    /** @throws ProtocolException dacă linia nu este un răspuns valid */
    public static Response fromJson(String line) {
        JsonElement root = Json.parse(line);
        if (root == null || !root.isJsonObject()) {
            throw new ProtocolException("Răspunsul trebuie să fie un obiect JSON");
        }
        JsonObject o = root.getAsJsonObject();
        long id = readId(o);
        String statusText = text(o, "status");
        if ("OK".equals(statusText)) {
            JsonElement d = o.get("data");
            if (d != null && !d.isJsonNull() && !d.isJsonObject()) {
                throw new ProtocolException("Câmpul \"data\" trebuie să fie un obiect", id);
            }
            return ok(id, d == null || d.isJsonNull() ? null : d.getAsJsonObject());
        }
        if ("ERROR".equals(statusText)) {
            String codeText = text(o, "code");
            ErrorCode code;
            try {
                code = ErrorCode.valueOf(codeText == null ? "" : codeText);
            } catch (IllegalArgumentException e) {
                throw new ProtocolException("Cod de eroare necunoscut: " + codeText, id);
            }
            return error(id, code, text(o, "message"));
        }
        throw new ProtocolException("Câmpul \"status\" trebuie să fie OK sau ERROR", id);
    }

    private static long readId(JsonObject o) {
        JsonElement e = o.get("id");
        if (e != null && e.isJsonPrimitive() && e.getAsJsonPrimitive().isNumber()) {
            try {
                return new BigDecimal(e.getAsString()).longValueExact();
            } catch (ArithmeticException | NumberFormatException ignored) {
                // cade în eroarea de mai jos
            }
        }
        throw new ProtocolException("Câmpul \"id\" lipsește sau nu este un număr întreg");
    }

    private static String text(JsonObject o, String key) {
        JsonElement e = o.get(key);
        if (e == null || e.isJsonNull()) {
            return null;
        }
        if (e.isJsonPrimitive()) {
            JsonPrimitive p = e.getAsJsonPrimitive();
            if (p.isString()) {
                return p.getAsString();
            }
        }
        throw new ProtocolException("Câmpul \"" + key + "\" trebuie să fie text");
    }
}