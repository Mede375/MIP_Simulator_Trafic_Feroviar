package ro.rail.common.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class DayTimeTest {

    @Test
    void storesMinutesInRange() {
        assertEquals(0, DayTime.ofMinutes(0).getMinutes());
        assertEquals(1439, DayTime.ofMinutes(1439).getMinutes());
        assertEquals(545, DayTime.of(9, 5).getMinutes());
    }

    @Test
    void rejectsMinutesOutOfRange() {
        assertThrows(IllegalArgumentException.class, () -> DayTime.ofMinutes(-1));
        assertThrows(IllegalArgumentException.class, () -> DayTime.ofMinutes(1440));
        assertThrows(IllegalArgumentException.class, () -> DayTime.of(24, 0));
        assertThrows(IllegalArgumentException.class, () -> DayTime.of(0, 60));
        assertThrows(IllegalArgumentException.class, () -> DayTime.of(-1, 0));
    }

    @Test
    void plusAddsMinutes() {
        assertEquals(DayTime.of(10, 30), DayTime.of(9, 45).plus(45));
        assertEquals(DayTime.of(23, 59), DayTime.of(23, 58).plus(1));
    }

    @Test
    void plusZeroKeepsValue() {
        assertEquals(DayTime.of(23, 59), DayTime.of(23, 59).plus(0));
    }

    @Test
    void plusPastEndOfDayThrows() {
        assertThrows(DayOverflowException.class, () -> DayTime.of(23, 59).plus(1));
        assertThrows(DayOverflowException.class, () -> DayTime.of(12, 0).plus(721));
        assertThrows(DayOverflowException.class, () -> DayTime.of(0, 0).plus(Integer.MAX_VALUE));
    }

    @Test
    void plusBeforeStartOfDayThrows() {
        assertThrows(DayOverflowException.class, () -> DayTime.of(0, 0).plus(-1));
        assertEquals(DayTime.of(0, 0), DayTime.of(0, 30).plus(-30));
    }

    @Test
    void isImmutable() {
        DayTime original = DayTime.of(8, 0);
        DayTime later = original.plus(30);
        assertEquals(DayTime.of(8, 0), original);
        assertEquals(DayTime.of(8, 30), later);
    }

    @Test
    void formatShowsHhMm() {
        assertEquals("00:00", DayTime.of(0, 0).format());
        assertEquals("09:05", DayTime.of(9, 5).format());
        assertEquals("23:59", DayTime.of(23, 59).format());
    }

    @Test
    void equalsAndCompare() {
        assertEquals(DayTime.of(7, 7), DayTime.ofMinutes(427));
        assertEquals(DayTime.of(7, 7).hashCode(), DayTime.ofMinutes(427).hashCode());
        assertNotEquals(DayTime.of(7, 7), DayTime.of(7, 8));
        assertTrue(DayTime.of(7, 7).compareTo(DayTime.of(7, 8)) < 0);
    }
}