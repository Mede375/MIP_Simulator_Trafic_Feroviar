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
        DelayEvent e = new DelayEvent(1, DAY, 2, 20, 15, DelayType.MANUAL);
        assertEquals(15, e.minutes());
        assertEquals(DelayType.MANUAL, e.type());
    }

    @Test
    void delayEventRejectsInvalidValues() {
        assertThrows(IllegalArgumentException.class, () -> new DelayEvent(0, DAY, 2, 20, 5, DelayType.MANUAL));
        assertThrows(IllegalArgumentException.class, () -> new DelayEvent(1, null, 2, 20, 5, DelayType.MANUAL));
        assertThrows(IllegalArgumentException.class, () -> new DelayEvent(1, DAY, 0, 20, 5, DelayType.MANUAL));
        assertThrows(IllegalArgumentException.class, () -> new DelayEvent(1, DAY, 2, 0, 5, DelayType.MANUAL));
        assertThrows(IllegalArgumentException.class, () -> new DelayEvent(1, DAY, 2, 20, 0, DelayType.MANUAL));
        assertThrows(IllegalArgumentException.class, () -> new DelayEvent(1, DAY, 2, 20, -3, DelayType.MANUAL));
        assertThrows(IllegalArgumentException.class, () -> new DelayEvent(1, DAY, 2, 20, 5, null));
    }

    @Test
    void conflictComputesExtraDelay() {
        Conflict c = new Conflict(20, 1, DAY, 2, t(8, 30), t(8, 42));
        assertEquals(12, c.extraDelayMinutes());
    }

    @Test
    void conflictRequiresGrantedAfterDesired() {
        assertThrows(IllegalArgumentException.class, () -> new Conflict(20, 1, DAY, 2, t(8, 30), t(8, 30)));
        assertThrows(IllegalArgumentException.class, () -> new Conflict(20, 1, DAY, 2, t(8, 30), t(8, 20)));
    }

    @Test
    void conflictRejectsInvalidValues() {
        assertThrows(IllegalArgumentException.class, () -> new Conflict(0, 1, DAY, 2, t(8, 0), t(8, 5)));
        assertThrows(IllegalArgumentException.class, () -> new Conflict(20, 0, DAY, 2, t(8, 0), t(8, 5)));
        assertThrows(IllegalArgumentException.class, () -> new Conflict(20, 1, null, 2, t(8, 0), t(8, 5)));
        assertThrows(IllegalArgumentException.class, () -> new Conflict(20, 1, DAY, 0, t(8, 0), t(8, 5)));
        assertThrows(IllegalArgumentException.class, () -> new Conflict(20, 1, DAY, 2, null, t(8, 5)));
        assertThrows(IllegalArgumentException.class, () -> new Conflict(20, 1, DAY, 2, t(8, 0), null));
    }
}