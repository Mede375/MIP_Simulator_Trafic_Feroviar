package ro.rail.server.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import ro.rail.common.model.DayOverflowException;
import ro.rail.common.model.DayTime;
import ro.rail.common.model.RouteStop;
import ro.rail.common.model.Train;
import ro.rail.common.model.TrainRun;

/** Integrarea DelayPropagator în SimulationService: previzualizarea unei întârzieri fără efecte. */
class SimulationServiceDelayTest {

    private static final LocalDate DAY = LocalDate.of(2026, 12, 28);

    private SimulationService service;

    private static Train train(String id, DayTime lastArrival) {
        return new Train(id, null, List.of(
                new RouteStop(1, "BRV", null, DayTime.of(8, 0)),
                new RouteStop(2, "PLO", DayTime.of(9, 0), DayTime.of(9, 5)),
                new RouteStop(3, "BUC", lastArrival, null)));
    }

    @BeforeEach
    void setUp() {
        List<TrainRun> runs = List.of(
                TrainRun.scheduled(train("IR1621", DayTime.of(11, 0)), DAY),
                TrainRun.scheduled(train("R2002", DayTime.of(23, 30)), DAY));
        RunStore store = new RunStore() {
            @Override
            public DaySnapshot loadCurrentDay() {
                return new DaySnapshot(DAY, runs);
            }

            @Override
            public DaySnapshot advanceDay() {
                throw new UnsupportedOperationException();
            }
        };
        service = new SimulationService(store, new ManualSimulationClock(DayTime.of(7, 0)));
        service.start();
    }

    @Test
    void previewShowsThePropagatedRun() {
        TrainRun preview = service.previewDelay("IR1621", 2, 10);

        assertEquals(DayTime.of(9, 10), preview.stopAt(2).actualArrival());
        assertEquals(DayTime.of(11, 10), preview.stopAt(3).actualArrival());
        assertEquals(0, preview.stopAt(1).delayMinutes());
    }

    @Test
    void previewDoesNotChangeTheStateInMemory() {
        TrainRun before = service.run("IR1621").orElseThrow();

        service.previewDelay("IR1621", 1, 45);

        assertEquals(before, service.run("IR1621").orElseThrow());
        assertEquals(0, service.run("IR1621").orElseThrow().stopAt(3).delayMinutes());
    }

    @Test
    void previewOfAnUnknownTrainIsRejected() {
        assertThrows(IllegalArgumentException.class, () -> service.previewDelay("NU-EXISTA", 1, 5));
        assertThrows(IllegalArgumentException.class, () -> service.previewDelay(null, 1, 5));
    }

    @Test
    void invalidSeqOrMinutesAreRejected() {
        assertThrows(IllegalArgumentException.class, () -> service.previewDelay("IR1621", 9, 5));
        assertThrows(IllegalArgumentException.class, () -> service.previewDelay("IR1621", 1, 0));
    }

    @Test
    void overflowPast2359IsDayOverflowAndLeavesTheStateAlone() {
        TrainRun before = service.run("R2002").orElseThrow();

        assertThrows(DayOverflowException.class, () -> service.previewDelay("R2002", 2, 31));

        assertEquals(before, service.run("R2002").orElseThrow());
    }

    @Test
    void previewBeforeStartIsAnError() {
        SimulationService fresh = new SimulationService(new RunStore() {
            @Override
            public DaySnapshot loadCurrentDay() {
                throw new UnsupportedOperationException();
            }

            @Override
            public DaySnapshot advanceDay() {
                throw new UnsupportedOperationException();
            }
        }, new ManualSimulationClock(DayTime.of(7, 0)));

        assertThrows(IllegalStateException.class, () -> fresh.previewDelay("IR1621", 1, 5));
    }
}