package ro.rail.common.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static ro.rail.common.model.TestFixtures.t;

import java.time.LocalDate;
import org.junit.jupiter.api.Test;

class DelayEventAndConflictTest {

    private static final LocalDate DAY = LocalDate.of(2026, 12, 7);

    @Test
    void createsValidDelayEvent() {
        DelayEvent e = new DelayEvent("T1", DAY, 2, "B", 15, DelayType.MANUAL);
        assertEquals(15, e.minutes());
        assertEquals(DelayType.MANUAL, e.type());
    }

    @Test
    void delayEventRejectsInvalidValues() {
        assertThrows(IllegalArgumentException.class, () -> new DelayEvent("", DAY, 2, "B", 5, DelayType.MANUAL));
        assertThrows(IllegalArgumentException.class, () -> new DelayEvent(null, DAY, 2, "B", 5, DelayType.MANUAL));
        assertThrows(IllegalArgumentException.class, () -> new DelayEvent("T1", DAY, 2, null, 5, DelayType.MANUAL));
        assertThrows(IllegalArgumentException.class, () -> new DelayEvent("T1", null, 2, "B", 5, DelayType.MANUAL));
        assertThrows(IllegalArgumentException.class, () -> new DelayEvent("T1", DAY, 0, "B", 5, DelayType.MANUAL));
        assertThrows(IllegalArgumentException.class, () -> new DelayEvent("T1", DAY, 2, "", 5, DelayType.MANUAL));
        assertThrows(IllegalArgumentException.class, () -> new DelayEvent("T1", DAY, 2, "B", 0, DelayType.MANUAL));
        assertThrows(IllegalArgumentException.class, () -> new DelayEvent("T1", DAY, 2, "B", -3, DelayType.MANUAL));
        assertThrows(IllegalArgumentException.class, () -> new DelayEvent("T1", DAY, 2, "B", 5, null));
    }

    @Test
    void conflictComputesExtraDelay() {
        Conflict c = new Conflict("B", "T1", DAY, 2, t(8, 30), t(8, 42));
        assertEquals(12, c.extraDelayMinutes());
    }

    @Test
    void conflictRequiresGrantedAfterDesired() {
        assertThrows(IllegalArgumentException.class, () -> new Conflict("B", "T1", DAY, 2, t(8, 30), t(8, 30)));
        assertThrows(IllegalArgumentException.class, () -> new Conflict("B", "T1", DAY, 2, t(8, 30), t(8, 20)));
    }

    @Test
    void conflictRejectsInvalidValues() {
        assertThrows(IllegalArgumentException.class, () -> new Conflict("", "T1", DAY, 2, t(8, 0), t(8, 5)));
        assertThrows(IllegalArgumentException.class, () -> new Conflict("B", "", DAY, 2, t(8, 0), t(8, 5)));
        assertThrows(IllegalArgumentException.class, () -> new Conflict("B", "T1", null, 2, t(8, 0), t(8, 5)));
        assertThrows(IllegalArgumentException.class, () -> new Conflict("B", "T1", DAY, 0, t(8, 0), t(8, 5)));
        assertThrows(IllegalArgumentException.class, () -> new Conflict("B", "T1", DAY, 2, null, t(8, 5)));
        assertThrows(IllegalArgumentException.class, () -> new Conflict("B", "T1", DAY, 2, t(8, 0), null));
    }
}