package ro.rail.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class ClientConfigTest {

    @Test
    void defaultsAreLocalhostAndTheServerDefaultPort() {
        ClientConfig c = ClientConfig.parse(new String[0]);

        assertEquals("localhost", c.host());
        assertEquals(5000, c.port());
        assertFalse(c.help());
    }

    @Test
    void positionalHostAndPort() {
        assertEquals("srv", ClientConfig.parse(new String[] {"srv"}).host());
        assertEquals(5000, ClientConfig.parse(new String[] {"srv"}).port());
        ClientConfig c = ClientConfig.parse(new String[] {"192.168.1.5", "6000"});
        assertEquals("192.168.1.5", c.host());
        assertEquals(6000, c.port());
    }

    @Test
    void namedOptionsInBothForms() {
        ClientConfig a = ClientConfig.parse(new String[] {"--host", "srv", "--port", "6001"});
        ClientConfig b = ClientConfig.parse(new String[] {"--host=srv", "--port=6001"});

        assertEquals("srv", a.host());
        assertEquals(6001, a.port());
        assertEquals(a, b);
    }

    @Test
    void helpIsRecognised() {
        assertTrue(ClientConfig.parse(new String[] {"--help"}).help());
        assertTrue(ClientConfig.parse(new String[] {"-h"}).help());
    }

    @Test
    void badInputIsRejectedWithAClearMessage() {
        assertTrue(message("--port").contains("--port"));
        assertTrue(message("--host", "--port", "5000").contains("--host"));
        assertTrue(message("srv", "abc").contains("număr"));
        assertTrue(message("srv", "0").contains("între 1 și 65535"));
        assertTrue(message("srv", "70000").contains("între 1 și 65535"));
        assertTrue(message("--nu-exista").contains("--nu-exista"));
        assertTrue(message("a", "5000", "c").contains("Prea multe"));
        assertTrue(message("--port=").contains("--port"));
    }

    private static String message(String... args) {
        return assertThrows(IllegalArgumentException.class, () -> ClientConfig.parse(args)).getMessage();
    }
}