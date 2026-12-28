package ro.rail.server.command;

import com.google.gson.JsonObject;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Level;
import java.util.logging.Logger;
import ro.rail.common.model.DayOverflowException;
import ro.rail.common.protocol.ErrorCode;
import ro.rail.common.protocol.Operation;
import ro.rail.common.protocol.ProtocolException;
import ro.rail.common.protocol.Request;
import ro.rail.common.protocol.Response;
import ro.rail.server.auth.AuthorizationService;
import ro.rail.server.auth.Session;
import ro.rail.server.db.DatabaseException;
import ro.rail.server.net.ClientConnection;
import ro.rail.server.net.RequestProcessor;

/**
 * Alege handlerul potrivit operației din cerere și îi transformă rezultatul sau excepția într-un {@link Response}.
 *
 * <ol>
 *   <li>Orice operație în afară de {@code LOGIN} cere un token valid; altfel răspunsul este {@code AUTH_REQUIRED}
 *       și handlerul nu se execută.</li>
 *   <li>Dacă dispatcherul are un {@link AuthorizationService}, verifică și permisiunea cerută de operație
 *       ({@code FORBIDDEN} dacă rolul nu o are) și pune sesiunea pe conexiune, ca handlerul s-o citească
 *       cu {@link #sessionOf(ClientConnection)}.</li>
 *   <li>Operația fără handler înregistrat primește {@code INTERNAL_ERROR} (verifică la pornire cu
 *       {@link #unregisteredOperations()}).</li>
 *   <li>Excepțiile handlerului devin coduri de eroare: {@link CommandException} → codul ei,
 *       {@code DayOverflowException} → DAY_OVERFLOW, {@code IllegalArgumentException} → VALIDATION,
 *       {@code DatabaseException} → DB_ERROR, orice altceva → INTERNAL_ERROR (fără detalii interne către client).</li>
 *   <li>La deconectare, sesiunea tokenului reținut de LOGIN în atributul {@link #TOKEN_ATTRIBUTE} se invalidează.</li>
 * </ol>
 *
 * <p>Handlerii se înregistrează înainte de pornirea serverului; după aceea clasa e sigură la acces concurent.
 */
public final class CommandDispatcher implements RequestProcessor {

    /** Atributul conexiunii în care LOGIN pune tokenul sesiunii (ca să fie invalidat la deconectare). */
    public static final String TOKEN_ATTRIBUTE = "token";

    /** Atributul conexiunii în care dispatcherul pune sesiunea cererii în curs (doar cu verificarea permisiunilor). */
    public static final String SESSION_ATTRIBUTE = "session";

    private static final Logger LOG = Logger.getLogger(CommandDispatcher.class.getName());

    private final SessionValidator sessions;
    private final AuthorizationService authorization;
    private final Map<Operation, CommandHandler> handlers = new ConcurrentHashMap<>();

    /**
     * Doar autentificare (token valid), fără verificarea permisiunilor. Pentru teste; serverul real
     * folosește {@link #CommandDispatcher(SessionValidator, AuthorizationService)}.
     */
    public CommandDispatcher(SessionValidator sessions) {
        this(sessions, null);
    }

    /** Autentificare și permisiuni: sesiunea se caută cu {@link SessionValidator#find}, iar lipsa ei înseamnă AUTH_REQUIRED. */
    public CommandDispatcher(SessionValidator sessions, AuthorizationService authorization) {
        this.sessions = Objects.requireNonNull(sessions, "sessions");
        this.authorization = authorization;
    }

    /** Sesiunea cererii în curs de procesare, sau {@code null} (la LOGIN sau fără verificarea permisiunilor). */
    public static Session sessionOf(ClientConnection connection) {
        Object session = connection.attribute(SESSION_ATTRIBUTE);
        return session instanceof Session s ? s : null;
    }

    /** @throws IllegalStateException dacă operația are deja un handler */
    public CommandDispatcher register(Operation operation, CommandHandler handler) {
        Objects.requireNonNull(operation, "operation");
        Objects.requireNonNull(handler, "handler");
        if (handlers.putIfAbsent(operation, handler) != null) {
            throw new IllegalStateException("Operația " + operation + " are deja un handler");
        }
        return this;
    }

    public boolean isRegistered(Operation operation) {
        return handlers.containsKey(operation);
    }

    /** Operațiile fără handler, în ordinea din {@link Operation}. Gol = serverul le acoperă pe toate. */
    public List<Operation> unregisteredOperations() {
        List<Operation> missing = new ArrayList<>();
        for (Operation op : Operation.values()) {
            if (!handlers.containsKey(op)) {
                missing.add(op);
            }
        }
        return missing;
    }

    @Override
    public Response process(Request request, ClientConnection connection) {
        long id = request.id();
        Operation op = request.op();

        Session session = null;
        if (op != Operation.LOGIN) {
            String token = request.token();
            if (token == null || token.isBlank()) {
                return authRequired(id);
            }
            if (authorization != null) {
                session = sessions.find(token).orElse(null);
                if (session == null) {
                    return authRequired(id);
                }
                try {
                    authorization.authorize(session, op);
                } catch (CommandException e) {
                    return Response.error(id, e.code(), e.getMessage());
                }
            } else if (!sessions.isValid(token)) {
                return authRequired(id);
            }
        }
        CommandHandler handler = handlers.get(op);
        if (handler == null) {
            LOG.warning(() -> "Operație fără handler: " + op);
            return Response.error(id, ErrorCode.INTERNAL_ERROR, "Operația " + op + " nu este disponibilă");
        }
        connection.setAttribute(SESSION_ATTRIBUTE, session);
        try {
            JsonObject data = handler.handle(request, connection);
            return Response.ok(id, data);
        } catch (Exception e) {
            return toError(id, op, e);
        } finally {
            connection.setAttribute(SESSION_ATTRIBUTE, null);
        }
    }

    @Override
    public void onDisconnect(ClientConnection connection) {
        connection.setAttribute(SESSION_ATTRIBUTE, null);
        Object token = connection.attribute(TOKEN_ATTRIBUTE);
        if (token == null) {
            return;
        }
        connection.setAttribute(TOKEN_ATTRIBUTE, null);
        try {
            sessions.invalidate(token.toString());
        } catch (RuntimeException e) {
            LOG.log(Level.WARNING, "Sesiunea nu a putut fi invalidată pentru " + connection, e);
        }
    }

    private static Response authRequired(long id) {
        return Response.error(id, ErrorCode.AUTH_REQUIRED, "Autentificați-vă mai întâi");
    }

    private static Response toError(long id, Operation op, Exception e) {
        if (e instanceof CommandException ce) {
            return Response.error(id, ce.code(), ce.getMessage());
        }
        if (e instanceof DayOverflowException) {
            return Response.error(id, ErrorCode.DAY_OVERFLOW, e.getMessage());
        }
        if (e instanceof IllegalArgumentException) {
            return Response.error(id, ErrorCode.VALIDATION, e.getMessage());
        }
        if (e instanceof ProtocolException pe) {
            return Response.error(id, pe.code(), pe.getMessage());
        }
        if (e instanceof DatabaseException) {
            LOG.log(Level.WARNING, "Eroare de bază de date la " + op, e);
            return Response.error(id, ErrorCode.DB_ERROR, "Eroare la accesul în baza de date");
        }
        LOG.log(Level.SEVERE, "Eroare neașteptată la " + op, e);
        return Response.error(id, ErrorCode.INTERNAL_ERROR, "Eroare internă a serverului");
    }
}