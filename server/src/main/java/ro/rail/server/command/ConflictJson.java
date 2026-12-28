package ro.rail.server.command;

import com.google.gson.JsonObject;
import ro.rail.common.model.Conflict;

/** Reprezentarea JSON a unui conflict, pentru răspunsurile către client. */
public final class ConflictJson {

    private ConflictJson() {
    }

    /**
     * {@code {"station","train","date","seq","wanted":"HH:MM","granted":"HH:MM","extraDelay":<minute>}}
     */
    public static JsonObject of(Conflict conflict) {
        JsonObject o = new JsonObject();
        o.addProperty("station", conflict.stationId());
        o.addProperty("train", conflict.trainId());
        o.addProperty("date", conflict.date().toString());
        o.addProperty("seq", conflict.seq());
        o.addProperty("wanted", conflict.desiredTime().format());
        o.addProperty("granted", conflict.grantedTime().format());
        o.addProperty("extraDelay", conflict.extraDelayMinutes());
        return o;
    }
}