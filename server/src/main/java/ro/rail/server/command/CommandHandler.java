package ro.rail.server.command;

import com.google.gson.JsonObject;
import ro.rail.common.protocol.Request;
import ro.rail.server.net.ClientConnection;

/**
 * Executarea unei singure operații (de exemplu {@code LIST_STATIONS}). Se înregistrează în
 * {@link CommandDispatcher} cu {@code register(operation, handler)}.
 *
 * <p>Handlerul întoarce doar datele răspunsului ({@code data}); id-ul cererii și starea OK le pune
 * dispatcherul. Erorile se semnalează prin excepții: {@link CommandException} pentru un cod anume,
 * {@code IllegalArgumentException} pentru date invalide, {@code DayOverflowException}, {@code DatabaseException};
 * dispatcherul le transformă în răspunsuri de eroare.
 */
@FunctionalInterface
public interface CommandHandler {

    /** @return datele răspunsului; {@code null} înseamnă un obiect gol */
    JsonObject handle(Request request, ClientConnection connection) throws Exception;
}