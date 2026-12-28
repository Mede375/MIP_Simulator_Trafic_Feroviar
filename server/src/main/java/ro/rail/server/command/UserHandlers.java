package ro.rail.server.command;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.util.List;
import ro.rail.common.model.Role;
import ro.rail.common.model.User;
import ro.rail.common.protocol.Operation;
import ro.rail.server.auth.Session;
import ro.rail.server.auth.UserService;

/**
 * Administrarea utilizatorilor, doar pentru ADMIN (permisiunea {@code MANAGE_USERS}, verificată de dispecer):
 * <ul>
 *   <li>{@code LIST_USERS} fără parametri: {@code {"count":2,"users":[{"id","username","role","active","createdAt"}]}}</li>
 *   <li>{@code CREATE_USER} cu {@code username}, {@code password}, {@code role}</li>
 *   <li>{@code UPDATE_USER} cu {@code id} și cel puțin unul dintre {@code role}, {@code active} (true/false),
 *       {@code password}</li>
 * </ul>
 * Răspunsurile nu conțin niciodată hash-ul parolei. Nu există ștergere de utilizatori: se dezactivează.
 */
public final class UserHandlers {

    private UserHandlers() {
    }

    public static void register(CommandDispatcher dispatcher, UserService userService) {
        dispatcher.register(Operation.LIST_USERS, (request, connection) -> {
            List<User> users = userService.listUsers();
            JsonArray array = new JsonArray();
            users.forEach(u -> array.add(json(u)));
            JsonObject data = new JsonObject();
            data.addProperty("count", users.size());
            data.add("users", array);
            return data;
        });

        dispatcher.register(Operation.CREATE_USER, (request, connection) -> {
            JsonObject p = request.params();
            String username = Params.requireString(p, "username");
            String password = Params.requireString(p, "password");
            Role role = parseRole(Params.requireString(p, "role"));
            return json(userService.createUser(username, password, role));
        });

        dispatcher.register(Operation.UPDATE_USER, (request, connection) -> {
            JsonObject p = request.params();
            Session session = CommandDispatcher.sessionOf(connection);
            long actorId = session == null ? -1 : session.userId();
            String role = Params.optString(p, "role");
            return json(userService.updateUser(actorId, Params.requireInt(p, "id"),
                    role == null ? null : parseRole(role), optBoolean(p, "active"), Params.optString(p, "password")));
        });
    }

    private static Role parseRole(String text) {
        try {
            return Role.valueOf(text.trim().toUpperCase());
        } catch (IllegalArgumentException e) {
            throw CommandException.validation("Rol necunoscut: " + text + " (ADMIN, OPERATOR sau VIEWER)");
        }
    }

    private static Boolean optBoolean(JsonObject params, String name) {
        JsonElement e = params.get(name);
        if (e == null || e.isJsonNull()) {
            return null;
        }
        if (!e.isJsonPrimitive() || !e.getAsJsonPrimitive().isBoolean()) {
            throw CommandException.validation("Câmpul \"" + name + "\" trebuie să fie true sau false");
        }
        return e.getAsBoolean();
    }

    static JsonObject json(User user) {
        JsonObject o = new JsonObject();
        o.addProperty("id", user.id());
        o.addProperty("username", user.username());
        o.addProperty("role", user.role().name());
        o.addProperty("active", user.active());
        o.addProperty("createdAt", user.createdAt());
        return o;
    }
}