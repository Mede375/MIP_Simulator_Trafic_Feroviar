package ro.rail.server.dao;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import ro.rail.common.model.DayTime;
import ro.rail.common.model.RunStop;
import ro.rail.common.model.Train;
import ro.rail.common.model.TrainRun;
import ro.rail.server.db.DatabaseException;

class JdbcTrainRunDaoTest extends DaoFixtures {

    @Test
    void insertThenFindByIdAndByTrainAndDateReturnTheSameRun() {
        TrainRun run = TrainRun.scheduled(ir1621(), DAY);
        long runId = tx(() -> runDao.insert(run));

        assertTrue(runId > 0);
        assertEquals(Optional.of(run), tx(() -> runDao.findById(runId)));
        assertEquals(Optional.of(run), tx(() -> runDao.findByTrainAndDate("IR1621", DAY)));
        assertEquals(3, count("SELECT COUNT(*) FROM run_stop"));
    }

    @Test
    void firstStopHasNoArrivalAndLastStopHasNoDeparture() {
        long runId = insertRun();
        TrainRun loaded = tx(() -> runDao.findById(runId)).orElseThrow();

        assertNull(loaded.stopAt(1).plannedArrival());
        assertNull(loaded.stopAt(1).actualArrival());
        assertEquals(DayTime.of(8, 0), loaded.stopAt(1).actualDeparture());
        assertNull(loaded.stopAt(3).plannedDeparture());
        assertNull(loaded.stopAt(3).actualDeparture());
        assertEquals("PRE", loaded.stopAt(2).stationId());
    }

    @Test
    void findReturnsEmptyWhenTheRunDoesNotExist() {
        assertEquals(Optional.empty(), tx(() -> runDao.findById(999L)));
        assertEquals(Optional.empty(), tx(() -> runDao.findByTrainAndDate("IR1621", DAY)));
        assertEquals(Optional.empty(), tx(() -> runDao.findByTrainAndDate("NOPE", DAY)));
    }

    @Test
    void updateStopsPersistsTheDelayAndKeepsEarlierStopsOnTime() {
        Train train = ir1621();
        TrainRun onTime = TrainRun.scheduled(train, DAY);
        long runId = tx(() -> runDao.insert(onTime));

        TrainRun late = new TrainRun(train, DAY, List.of(
                onTime.stopAt(1), onTime.stopAt(2).withDelay(10), onTime.stopAt(3).withDelay(10)));
        assertTrue(tx(() -> runDao.updateStops(runId, late)));

        TrainRun loaded = tx(() -> runDao.findById(runId)).orElseThrow();
        assertEquals(late, loaded);
        assertEquals(0, loaded.stopAt(1).delayMinutes());
        assertEquals(10, loaded.stopAt(2).delayMinutes());
        assertEquals(DayTime.of(8, 35), loaded.stopAt(2).actualArrival());
        assertEquals(DayTime.of(8, 38), loaded.stopAt(2).actualDeparture());
        assertEquals(DayTime.of(10, 40), loaded.stopAt(3).actualArrival());
        assertEquals(DayTime.of(8, 25), loaded.stopAt(2).plannedArrival());
        assertEquals(10, count("SELECT delay_min FROM run_stop WHERE run_id = " + runId + " AND seq = 2"));
    }

    @Test
    void updateStopsReturnsFalseForAMissingRun() {
        TrainRun run = TrainRun.scheduled(ir1621(), DAY);
        assertFalse(tx(() -> runDao.updateStops(999L, run)));
    }

    @Test
    void findByDateReturnsOnlyThatDayOrderedByTrainId() {
        tx(() -> {
            trainDao.insert(train("IR1501", DayTime.of(7, 0)));
            return null;
        });
        Train ir1501 = tx(() -> trainDao.findById("IR1501")).orElseThrow();
        LocalDate tomorrow = DAY.plusDays(1);
        tx(() -> {
            runDao.insert(TrainRun.scheduled(ir1621(), DAY));
            runDao.insert(TrainRun.scheduled(ir1501, DAY));
            runDao.insert(TrainRun.scheduled(ir1621(), tomorrow));
            return null;
        });

        List<TrainRun> today = tx(() -> runDao.findByDate(DAY));
        assertEquals(List.of("IR1501", "IR1621"), today.stream().map(r -> r.train().id()).toList());
        assertEquals(1, tx(() -> runDao.findByDate(tomorrow)).size());
        assertTrue(tx(() -> runDao.findByDate(DAY.plusDays(2))).isEmpty());
    }

    @Test
    void deleteRemovesTheRunAndItsStops() {
        long runId = insertRun();

        assertTrue(tx(() -> runDao.delete(runId)));
        assertEquals(Optional.empty(), tx(() -> runDao.findById(runId)));
        assertEquals(0, count("SELECT COUNT(*) FROM run_stop"));
        assertFalse(tx(() -> runDao.delete(runId)));
    }

    @Test
    void secondRunForTheSameTrainAndDayIsRejectedAndTheFirstStaysIntact() {
        insertRun();
        TrainRun duplicate = TrainRun.scheduled(ir1621(), DAY);

        assertThrows(DatabaseException.class, () -> tx(() -> runDao.insert(duplicate)));
        assertEquals(1, count("SELECT COUNT(*) FROM train_run"));
        assertEquals(3, count("SELECT COUNT(*) FROM run_stop"));
    }

    @Test
    void runForAnUnknownTrainIsRejectedAndLeavesNothingBehind() {
        Train ghost = train("NOPE", DayTime.of(6, 0));
        TrainRun orphan = TrainRun.scheduled(ghost, DAY);

        assertThrows(DatabaseException.class, () -> tx(() -> runDao.insert(orphan)));
        assertEquals(0, count("SELECT COUNT(*) FROM train_run"));
        assertEquals(0, count("SELECT COUNT(*) FROM run_stop"));
    }

    @Test
    void deletingTheTrainDeletesItsRunsAndStops() {
        insertRun();

        assertTrue(tx(() -> trainDao.delete("IR1621")));
        assertEquals(0, count("SELECT COUNT(*) FROM train_run"));
        assertEquals(0, count("SELECT COUNT(*) FROM run_stop"));
    }

    @Test
    void stopsOfARunAreReadInSeqOrder() {
        long runId = insertRun();
        TrainRun loaded = tx(() -> runDao.findById(runId)).orElseThrow();

        assertEquals(List.of(1, 2, 3), loaded.stops().stream().map(RunStop::seq).toList());
    }
}