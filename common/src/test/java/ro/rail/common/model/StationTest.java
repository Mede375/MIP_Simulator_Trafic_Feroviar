package ro.rail.common.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;

class StationTest {

    @Test
    void createsValidStation() {
        Station s = new Station(1, "  Brașov ", 4);
        assertEquals("Brașov", s.name());
        assertEquals(4, s.lineCount());
    }

    @Test
    void rejectsInvalidValues() {
        assertThrows(IllegalArgumentException.class, () -> new Station(0, "A", 1));
        assertThrows(IllegalArgumentException.class, () -> new Station(1, null, 1));
        assertThrows(IllegalArgumentException.class, () -> new Station(1, "  ", 1));
        assertThrows(IllegalArgumentException.class, () -> new Station(1, "A", 0));
    }
}
