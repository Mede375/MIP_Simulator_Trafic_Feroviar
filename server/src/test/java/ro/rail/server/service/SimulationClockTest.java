package ro.rail.server.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Test;
import ro.rail.common.model.DayTime;

class SimulationClockTest {

    private static Clock fixedAt(int hour, int minute) {
        return Clock.fixed(Instant.parse(String.format("2026-12-28T%02d:%02d:30Z", hour, minute)), ZoneOffset.UTC);
    }

    @Test
    void manualClockStaysWhereTheTestPutsIt() {
        ManualSimulationClock clock = new ManualSimulationClock(DayTime.of(8, 0));
        assertEquals(DayTime.of(8, 0), clock.now());

        clock.setNow(DayTime.of(13, 45));

        assertEquals(DayTime.of(13, 45), clock.now());
    }

    @Test
    void manualClockRejectsNull() {
        assertThrows(NullPointerException.class, () -> new ManualSimulationClock(null));
        assertThrows(NullPointerException.class, () -> new ManualSimulationClock(DayTime.of(1, 0)).setNow(null));
    }

    @Test
    void systemClockFollowsTheBaseClock() {
        SimulationClock clock = new SystemSimulationClock(fixedAt(9, 15));

        assertEquals(DayTime.of(9, 15), clock.now());
    }

    @Test
    void setNowShiftsTheSimulationFromTheBaseClock() {
        SimulationClock clock = new SystemSimulationClock(fixedAt(9, 15));

        clock.setNow(DayTime.of(14, 0));
        assertEquals(DayTime.of(14, 0), clock.now());

        clock.setNow(DayTime.of(0, 0));
        assertEquals(DayTime.of(0, 0), clock.now());
    }

    /** Ceas de bază pe care testul îl poate înainta. */
    private static final class MovableClock extends Clock {
        private Instant instant;

        MovableClock(Instant instant) {
            this.instant = instant;
        }

        void advanceMinutes(long minutes) {
            instant = instant.plusSeconds(minutes * 60);
        }

        @Override
        public ZoneOffset getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(java.time.ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return instant;
        }
    }

    @Test
    void theClockAdvancesWithTheBaseClockAfterSetNow() {
        MovableClock base = new MovableClock(Instant.parse("2026-12-28T09:00:00Z"));
        SimulationClock clock = new SystemSimulationClock(base);
        clock.setNow(DayTime.of(14, 0));

        base.advanceMinutes(25);

        assertEquals(DayTime.of(14, 25), clock.now());
    }

    @Test
    void theValueIsClampedToTheServiceDay() {
        MovableClock base = new MovableClock(Instant.parse("2026-12-28T09:00:00Z"));
        SimulationClock clock = new SystemSimulationClock(base);
        clock.setNow(DayTime.of(23, 50));

        base.advanceMinutes(30); // ar trece de miezul nopții

        assertEquals(DayTime.of(23, 59), clock.now());

        clock.setNow(DayTime.of(0, 5));
        base.advanceMinutes(-60); // ar ieși înaintea orei 00:00

        assertEquals(DayTime.of(0, 0), clock.now());
    }

    @Test
    void systemFactoryGivesAWorkingClock() {
        DayTime now = SimulationClock.system().now();

        assertEquals(now, DayTime.ofMinutes(now.getMinutes()));
    }

    @Test
    void systemClockRejectsNull() {
        assertThrows(NullPointerException.class, () -> new SystemSimulationClock(null));
        assertThrows(NullPointerException.class, () -> new SystemSimulationClock(fixedAt(1, 0)).setNow(null));
    }
}