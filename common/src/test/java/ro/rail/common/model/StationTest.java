package ro.rail.common.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;

class StationTest {

    @Test
    void createsValidStation() {
        Station s = new Station("BRV", "  Brașov ", 4);
        assertEquals("BRV", s.id());
        assertEquals("Brașov", s.name());
        assertEquals(4, s.lineCount());
    }

    @Test
    void rejectsInvalidValues() {
        assertThrows(IllegalArgumentException.class, () -> new Station("", "A", 1));
        assertThrows(IllegalArgumentException.class, () -> new Station(null, "A", 1));
        assertThrows(IllegalArgumentException.class, () -> new Station("  ", "A", 1));
        assertThrows(IllegalArgumentException.class, () -> new Station("BRV", null, 1));
        assertThrows(IllegalArgumentException.class, () -> new Station("BRV", "  ", 1));
        assertThrows(IllegalArgumentException.class, () -> new Station("BRV", "A", 0));
    }
}
