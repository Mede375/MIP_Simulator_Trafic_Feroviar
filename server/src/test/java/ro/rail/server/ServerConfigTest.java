package ro.rail.server;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.util.Map;
import org.junit.jupiter.api.Test;
import ro.rail.server.importer.ImportMode;

class ServerConfigTest {

    private static ServerConfig parse(String... args) {
        return ServerConfig.parse(args, Map.of());
    }

    @Test
    void noArgumentsGiveTheDefaults() {
        ServerConfig c = parse();

        assertEquals(5000, c.port());
        assertEquals(Path.of("rail.db"), c.dbFile());
        assertEquals(Path.of("data/exemplu_import.json"), c.dataFile());
        assertNull(c.importMode());
        assertTrue(c.admin().isAbsent());
        assertEquals(64, c.maxClients());
        assertEquals(0, c.idleTimeoutSeconds());
        assertFalse(c.help());
    }

    @Test
    void everyOptionIsRead() {
        ServerConfig c = parse("--port", "6000", "--db", "x/rail.db", "--data", "d.json", "--init",
                "--admin-user", "admin", "--admin-password", "Admin#2026", "--max-clients", "8",
                "--idle-timeout", "120");

        assertEquals(6000, c.port());
        assertEquals(Path.of("x/rail.db"), c.dbFile());
        assertEquals(Path.of("d.json"), c.dataFile());
        assertEquals(ImportMode.INIT, c.importMode());
        assertEquals("admin", c.admin().username());
        assertEquals("Admin#2026", c.admin().password());
        assertEquals(8, c.maxClients());
        assertEquals(120, c.idleTimeoutSeconds());
    }

    @Test
    void theEqualsFormIsAccepted() {
        ServerConfig c = parse("--port=6001", "--db=a.db", "--reset", "--admin-user=boss", "--admin-password=Parola#123");

        assertEquals(6001, c.port());
        assertEquals(Path.of("a.db"), c.dbFile());
        assertEquals(ImportMode.RESET, c.importMode());
        assertEquals("boss", c.admin().username());
    }

    @Test
    void theAdminCanComeFromTheEnvironment() {
        ServerConfig c = ServerConfig.parse(new String[] {"--init"},
                Map.of("RAIL_ADMIN_USER", "envadmin", "RAIL_ADMIN_PASSWORD", "Parola#123"));

        assertEquals("envadmin", c.admin().username());
    }

    @Test
    void portZeroMeansAnyFreePort() {
        assertEquals(0, parse("--port", "0").port());
    }

    @Test
    void helpIsRecognised() {
        assertTrue(parse("--help").help());
        assertTrue(parse("-h").help());
    }

    @Test
    void initAndResetTogetherAreRejectedButRepeatingOneIsFine() {
        assertThrows(IllegalArgumentException.class, () -> parse("--init", "--reset"));
        assertEquals(ImportMode.INIT, parse("--init", "--init").importMode());
    }

    @Test
    void invalidInputIsRejectedWithAClearMessage() {
        assertTrue(assertThrows(IllegalArgumentException.class, () -> parse("--nu-exista"))
                .getMessage().contains("--nu-exista"));
        assertTrue(assertThrows(IllegalArgumentException.class, () -> parse("--port"))
                .getMessage().contains("--port"));
        assertTrue(assertThrows(IllegalArgumentException.class, () -> parse("--port", "--init"))
                .getMessage().contains("--port"));
        assertTrue(assertThrows(IllegalArgumentException.class, () -> parse("--port", "abc"))
                .getMessage().contains("număr"));
        assertThrows(IllegalArgumentException.class, () -> parse("--port", "70000"));
        assertThrows(IllegalArgumentException.class, () -> parse("--port", "-1"));
        assertThrows(IllegalArgumentException.class, () -> parse("--max-clients", "0"));
        assertThrows(IllegalArgumentException.class, () -> parse("--idle-timeout", "-5"));
        assertThrows(IllegalArgumentException.class, () -> parse("--db="));
        assertThrows(IllegalArgumentException.class, () -> parse("--admin-user"));
        assertThrows(IllegalArgumentException.class, () -> parse("rail.db"));
    }
}