package ro.rail.client.command;

import com.google.gson.JsonObject;
import java.util.Objects;
import ro.rail.common.protocol.Operation;

/**
 * Rezultatul parsării unei linii: o cerere pentru server ({@link Kind#REQUEST}) sau o comandă locală
 * ({@link Kind#HELP}, {@link Kind#EXIT}).
 *
 * @param operation operația, doar pentru {@code REQUEST}
 * @param params    parametrii cererii (obiect gol dacă nu are)
 * @param topic     pentru {@code HELP}: comanda despre care se cere ajutor, sau {@code null}
 */
public record ParsedCommand(Kind kind, Operation operation, JsonObject params, String topic) {

    public enum Kind { REQUEST, HELP, EXIT }

    public ParsedCommand {
        Objects.requireNonNull(kind, "kind");
        if (kind == Kind.REQUEST) {
            Objects.requireNonNull(operation, "operation");
        }
        params = params == null ? new JsonObject() : params;
    }

    public static ParsedCommand request(Operation operation, JsonObject params) {
        return new ParsedCommand(Kind.REQUEST, operation, params, null);
    }

    public static ParsedCommand help(String topic) {
        return new ParsedCommand(Kind.HELP, null, null, topic);
    }

    public static ParsedCommand exit() {
        return new ParsedCommand(Kind.EXIT, null, null, null);
    }
}