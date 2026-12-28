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
}