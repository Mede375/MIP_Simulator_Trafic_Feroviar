package ro.rail.server.command;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

/** Citirea câmpurilor din {@code params}; un câmp greșit devine o eroare {@code VALIDATION} pentru client. */
public final class Params {

    private Params() {
    }

    /** @throws CommandException VALIDATION dacă lipsește, nu e text sau e gol */
    public static String requireString(JsonObject params, String name) {
        String value = optString(params, name);
        if (value == null || value.isBlank()) {
            throw CommandException.validation("Câmpul \"" + name + "\" este obligatoriu");
        }
        return value;
    }

    /** @return textul câmpului sau {@code null} dacă lipsește; VALIDATION dacă există dar nu e text */
    public static String optString(JsonObject params, String name) {
        JsonElement e = params.get(name);
        if (e == null || e.isJsonNull()) {
            return null;
        }
        if (!e.isJsonPrimitive() || !e.getAsJsonPrimitive().isString()) {
            throw CommandException.validation("Câmpul \"" + name + "\" trebuie să fie text");
        }
        return e.getAsString();
    }

    /** @throws CommandException VALIDATION dacă lipsește sau nu este un număr întreg */
    public static int requireInt(JsonObject params, String name) {
        Integer value = optInt(params, name);
        if (value == null) {
            throw CommandException.validation("Câmpul \"" + name + "\" este obligatoriu");
        }
        return value;
    }

    /** @return numărul întreg al câmpului sau {@code null} dacă lipsește; VALIDATION dacă există dar nu e întreg */
    public static Integer optInt(JsonObject params, String name) {
        JsonElement e = params.get(name);
        if (e == null || e.isJsonNull()) {
            return null;
        }
        if (!e.isJsonPrimitive() || !e.getAsJsonPrimitive().isNumber()) {
            throw CommandException.validation("Câmpul \"" + name + "\" trebuie să fie un număr întreg");
        }
        try {
            return new java.math.BigDecimal(e.getAsString()).intValueExact();
        } catch (ArithmeticException | NumberFormatException ex) {
            throw CommandException.validation("Câmpul \"" + name + "\" trebuie să fie un număr întreg");
        }
    }
}