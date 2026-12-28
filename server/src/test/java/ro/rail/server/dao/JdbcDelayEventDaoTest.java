package ro.rail.server.dao;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import ro.rail.common.model.Conflict;
import ro.rail.common.model.DayTime;
import ro.rail.common.model.DelayEvent;
import ro.rail.common.model.DelayType;
import ro.rail.common.model.Role;
import ro.rail.common.model.User;
import ro.rail.server.db.DatabaseException;

class JdbcDelayEventDaoTest extends DaoFixtures {

    private static DelayEvent manualAtPredeal(int minutes) {
        return new DelayEvent("IR1621", DAY, 2, "PRE", minutes, DelayType.MANUAL);
    }

    private long insertUser() {
        return tx(() -> userDao.insert(User.newUser("ana", "pbkdf2$1$salt$hash", Role.OPERATOR))).id();
    }

    @Test
    void insertManualDelayThenFindByIdReturnsTheSameEventWithTheStationFromTheRoute() {
        long runId = insertRun();
        long userId = insertUser();
        DelayEvent event = manualAtPredeal(10);

        long id = tx(() -> delayDao.insert(event, runId, userId, null, CREATED_AT));

        assertTrue(id > 0);
        assertEquals(Optional.of(event), tx(() -> delayDao.findById(id)));
        assertEquals("PRE", tx(() -> delayDao.findById(id)).orElseThrow().stationId());
    }

    @Test
    void manualDelayKeepsTheUserAndNoConflictLink() {
        long runId = insertRun();
        long userId = insertUser();
        long id = tx(() -> delayDao.insert(manualAtPredeal(10), runId, userId, null, CREATED_AT));

        assertEquals(1, count("SELECT COUNT(*) FROM delay_event WHERE id = " + id + " AND user_id = " + userId
                + " AND conflict_id IS NULL"));
    }

    @Test
    void conflictDelayKeepsTheConflictLinkAndNoUser() {
        long runId = insertRun();
        long conflictId = tx(() -> conflictDao.insert(
                new Conflict("PRE", "IR1621", DAY, 2, DayTime.of(8, 25), DayTime.of(8, 37)), runId, 3, CREATED_AT));
        DelayEvent event = new DelayEvent("IR1621", DAY, 2, "PRE", 12, DelayType.CONFLICT);

        long id = tx(() -> delayDao.insert(event, runId, null, conflictId, CREATED_AT));

        assertEquals(Optional.of(event), tx(() -> delayDao.findById(id)));
        assertEquals(1, count("SELECT COUNT(*) FROM delay_event WHERE id = " + id + " AND user_id IS NULL"
                + " AND conflict_id = " + conflictId));
    }

    @Test
    void findByIdReturnsEmptyWhenMissing() {
        assertEquals(Optional.empty(), tx(() -> delayDao.findById(999L)));
    }

    @Test
    void findByRunIdReturnsTheEventsOfThatRunInInsertionOrder() {
        long runId = insertRun();
        long userId = insertUser();
        DelayEvent atPredeal = manualAtPredeal(10);
        DelayEvent atBucharest = new DelayEvent("IR1621", DAY, 3, "BUC", 4, DelayType.MANUAL);
        tx(() -> {
            delayDao.insert(atPredeal, runId, userId, null, CREATED_AT);
            delayDao.insert(atBucharest, runId, userId, null, CREATED_AT);
            return null;
        });

        assertEquals(List.of(atPredeal, atBucharest), tx(() -> delayDao.findByRunId(runId)));
        assertTrue(tx(() -> delayDao.findByRunId(999L)).isEmpty());
    }

    @Test
    void deleteRemovesTheEventAndReturnsFalseWhenMissing() {
        long runId = insertRun();
        long userId = insertUser();
        long id = tx(() -> delayDao.insert(manualAtPredeal(10), runId, userId, null, CREATED_AT));

        assertTrue(tx(() -> delayDao.delete(id)));
        assertEquals(Optional.empty(), tx(() -> delayDao.findById(id)));
        assertFalse(tx(() -> delayDao.delete(id)));
    }

    @Test
    void eventForAnUnknownRunIsRejected() {
        long userId = insertUser();

        assertThrows(DatabaseException.class,
                () -> tx(() -> delayDao.insert(manualAtPredeal(10), 999L, userId, null, CREATED_AT)));
        assertEquals(0, count("SELECT COUNT(*) FROM delay_event"));
    }

    @Test
    void eventWithAnUnknownUserIsRejected() {
        long runId = insertRun();

        assertThrows(DatabaseException.class,
                () -> tx(() -> delayDao.insert(manualAtPredeal(10), runId, 999L, null, CREATED_AT)));
        assertEquals(0, count("SELECT COUNT(*) FROM delay_event"));
    }

    @Test
    void userWhoEnteredADelayCannotBeDeleted() {
        long runId = insertRun();
        long userId = insertUser();
        tx(() -> delayDao.insert(manualAtPredeal(10), runId, userId, null, CREATED_AT));

        assertThrows(DatabaseException.class, () -> tx(() -> userDao.delete(userId)));
        assertTrue(tx(() -> userDao.findById(userId)).isPresent());
    }

    @Test
    void deletingTheConflictKeepsTheDelayEventButClearsTheLink() {
        long runId = insertRun();
        long conflictId = tx(() -> conflictDao.insert(
                new Conflict("PRE", "IR1621", DAY, 2, DayTime.of(8, 25), DayTime.of(8, 37)), runId, 3, CREATED_AT));
        long eventId = tx(() -> delayDao.insert(
                new DelayEvent("IR1621", DAY, 2, "PRE", 12, DelayType.CONFLICT), runId, null, conflictId, CREATED_AT));

        assertTrue(tx(() -> conflictDao.delete(conflictId)));

        assertTrue(tx(() -> delayDao.findById(eventId)).isPresent());
        assertEquals(1, count("SELECT COUNT(*) FROM delay_event WHERE id = " + eventId + " AND conflict_id IS NULL"));
    }

    @Test
    void deletingTheRunDeletesItsDelayEvents() {
        long runId = insertRun();
        long userId = insertUser();
        tx(() -> delayDao.insert(manualAtPredeal(10), runId, userId, null, CREATED_AT));

        assertTrue(tx(() -> runDao.delete(runId)));
        assertEquals(0, count("SELECT COUNT(*) FROM delay_event"));
    }
}