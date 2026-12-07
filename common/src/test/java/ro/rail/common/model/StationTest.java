package ro.rail.common.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;

class StationTest {

    @Test
    void createsValidStationAndTrimsText() {
        Station s = new Station(" BRV ", "  Brașov ", 4);
        assertEquals("BRV", s.id());
        assertEquals("Brașov", s.name());
        assertEquals(4, s.platforms());
        assertEquals(4, s.capacity());
    }

    @Test
    void rejectsInvalidValues() {
        assertThrows(IllegalArgumentException.class, () -> new Station(null, "A", 1));
        assertThrows(IllegalArgumentException.class, () -> new Station("  ", "A", 1));
        assertThrows(IllegalArgumentException.class, () -> new Station("A", null, 1));
        assertThrows(IllegalArgumentException.class, () -> new Station("A", "  ", 1));
        assertThrows(IllegalArgumentException.class, () -> new Station("A", "B", 0));
        assertThrows(IllegalArgumentException.class, () -> new Station("A", "B", -1));
    }
}