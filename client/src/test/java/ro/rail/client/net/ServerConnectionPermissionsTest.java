package ro.rail.client.net;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.util.Set;
import org.junit.jupiter.api.Test;
import ro.rail.common.protocol.Operation;
import ro.rail.common.protocol.Response;

class ServerConnectionPermissionsTest {

    private static JsonObject loginData(String... permissions) {
        JsonObject d = new JsonObject();
        d.addProperty("token", "t");
        d.addProperty("username", "ana");
        d.addProperty("role", "VIEWER");
        JsonArray array = new JsonArray();
        for (String p : permissions) {
            array.add(p);
        }
        d.add("permissions", array);
        return d;
    }

    private static FakeServer.Behavior loginThenOk(JsonObject login) {
        return (request, io, socket) -> {
            io.send(Response.ok(request.id(), request.op() == Operation.LOGIN ? login : new JsonObject()));
            return true;
        };
    }

    @Test
    void permissionsComeFromLoginAndAreForgottenOnLogout() throws Exception {
        try (FakeServer server = new FakeServer(loginThenOk(loginData("VIEW_NETWORK", "GENERATE_REPORTS")));
             ServerConnection c = ServerConnection.connect("127.0.0.1", server.port(), 2_000, 2_000)) {
            assertTrue(c.permissions().isEmpty());
            assertFalse(c.hasPermission("VIEW_NETWORK"));

            c.send(Operation.LOGIN, null);

            assertEquals(Set.of("VIEW_NETWORK", "GENERATE_REPORTS"), c.permissions());
            assertTrue(c.hasPermission("VIEW_NETWORK"));
            assertFalse(c.hasPermission("EDIT_NETWORK"));

            c.send(Operation.LOGOUT, null);

            assertTrue(c.permissions().isEmpty());
        }
    }

    @Test
    void aLoginAnswerWithoutPermissionsMeansNone() throws Exception {
        JsonObject noPermissions = loginData();
        noPermissions.remove("permissions");
        try (FakeServer server = new FakeServer(loginThenOk(noPermissions));
             ServerConnection c = ServerConnection.connect("127.0.0.1", server.port(), 2_000, 2_000)) {
            c.send(Operation.LOGIN, null);

            assertTrue(c.isLoggedIn());
            assertTrue(c.permissions().isEmpty());
        }
    }
}