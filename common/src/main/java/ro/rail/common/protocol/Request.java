package ro.rail.common.protocol;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import java.math.BigDecimal;
import java.util.Objects;

/**
 * Cerere client → server: {@code {"id":7,"op":"ADD_DELAY","token":"...","params":{...}}}.
 * {@code token} lipsește la LOGIN; {@code params} poate lipsi (este atunci un obiect gol).
 */
public record Request(long id, Operation op, String token, JsonObject params) {

    public Request {
        Objects.requireNonNull(op, "op");
        params = params == null ? new JsonObject() : params;
    }

    public String toJson() {
        JsonObject o = new JsonObject();
        o.addProperty("id", id);
        o.addProperty("op", op.name());
        if (token != null) {
            o.addProperty("token", token);
        }
        o.add("params", params);
        return Json.write(o);
    }

    /** @throws ProtocolException (BAD_REQUEST) dacă linia nu este o cerere validă */
    public static Request fromJson(String line) {
        JsonElement root = Json.parse(line);
        if (root == null || !root.isJsonObject()) {
            throw new ProtocolException("Cererea trebuie să fie un obiect JSON");
        }
        JsonObject o = root.getAsJsonObject();
        long id = readId(o);

        JsonElement opElement = o.get("op");
        if (opElement == null || !isString(opElement)) {
            throw new ProtocolException("Câmpul \"op\" lipsește sau nu este text", id);
        }
        Operation op;
        try {
            op = Operation.fromString(opElement.getAsString());
        } catch (IllegalArgumentException e) {
            throw new ProtocolException(e.getMessage(), id);
        }

        String token = null;
        JsonElement tokenElement = o.get("token");
        if (tokenElement != null && !tokenElement.isJsonNull()) {
            if (!isString(tokenElement)) {
                throw new ProtocolException("Câmpul \"token\" trebuie să fie text", id);
            }
            token = tokenElement.getAsString();
        }

        JsonObject params = new JsonObject();
        JsonElement paramsElement = o.get("params");
        if (paramsElement != null && !paramsElement.isJsonNull()) {
            if (!paramsElement.isJsonObject()) {
                throw new ProtocolException("Câmpul \"params\" trebuie să fie un obiect", id);
            }
            params = paramsElement.getAsJsonObject();
        }
        return new Request(id, op, token, params);
    }

    private static long readId(JsonObject o) {
        JsonElement e = o.get("id");
        if (e != null && e.isJsonPrimitive()) {
            JsonPrimitive p = e.getAsJsonPrimitive();
            if (p.isNumber()) {
                try {
                    return new BigDecimal(p.getAsString()).longValueExact();
                } catch (ArithmeticException | NumberFormatException ignored) {
                    // cade în eroarea de mai jos
                }
            }
        }
        throw new ProtocolException("Câmpul \"id\" lipsește sau nu este un număr întreg");
    }

    private static boolean isString(JsonElement e) {
        return e.isJsonPrimitive() && e.getAsJsonPrimitive().isString();
    }
}