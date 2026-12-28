package ro.rail.server.command;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import ro.rail.common.protocol.Operation;
import ro.rail.server.auth.AuthService;
import ro.rail.server.auth.AuthorizationService;
import ro.rail.server.auth.Permission;
import ro.rail.server.auth.Session;
import ro.rail.server.net.ClientConnection;

/**
 * Handlerii pentru {@code LOGIN} și {@code LOGOUT}.
 *
 * <p>LOGIN primește {@code {"username":"...","password":"..."}} și întoarce
 * {@code {"token","username","role","permissions":[...]}}; tokenul se reține și pe conexiune, ca sesiunea să
 * se încheie la deconectare. Un al doilea LOGIN pe aceeași conexiune încheie sesiunea veche.
 * LOGOUT încheie sesiunea tokenului din cerere.
 */
public final class AuthHandlers {

    private AuthHandlers() {
    }

    public static void register(CommandDispatcher dispatcher, AuthService auth, AuthorizationService authz) {
        dispatcher.register(Operation.LOGIN, (request, connection) -> {
            String username = Params.requireString(request.params(), "username");
            String password = Params.requireString(request.params(), "password");

            Session session = auth.login(username, password);

            Object previous = connection.attribute(CommandDispatcher.TOKEN_ATTRIBUTE);
            if (previous != null) {
                auth.logout(previous.toString());
            }
            connection.setAttribute(CommandDispatcher.TOKEN_ATTRIBUTE, session.token());
            return loginData(session, authz);
        });

        dispatcher.register(Operation.LOGOUT, (request, connection) -> {
            auth.logout(request.token());
            forgetToken(connection, request.token());
            return null;
        });
    }

    private static JsonObject loginData(Session session, AuthorizationService authz) {
        JsonArray permissions = new JsonArray();
        for (Permission p : authz.permissionsOf(session.role())) {
            permissions.add(p.name());
        }
        JsonObject data = new JsonObject();
        data.addProperty("token", session.token());
        data.addProperty("username", session.username());
        data.addProperty("role", session.role().name());
        data.add("permissions", permissions);
        return data;
    }

    private static void forgetToken(ClientConnection connection, String token) {
        Object current = connection.attribute(CommandDispatcher.TOKEN_ATTRIBUTE);
        if (current != null && current.toString().equals(token)) {
            connection.setAttribute(CommandDispatcher.TOKEN_ATTRIBUTE, null);
        }
    }
}