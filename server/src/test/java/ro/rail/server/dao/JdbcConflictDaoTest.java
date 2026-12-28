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
import ro.rail.server.db.DatabaseException;

class JdbcConflictDaoTest extends DaoFixtures {

    private static Conflict atPredeal(int wantedMinute, int grantedMinute) {
        return new Conflict("PRE", "IR1621", DAY, 2, DayTime.of(8, wantedMinute), DayTime.of(8, grantedMinute));
    }

    @Test
    void insertThenFindByIdReturnsTheSameConflict() {
        long runId = insertRun();
        Conflict conflict = atPredeal(25, 37);

        long id = tx(() -> conflictDao.insert(conflict, runId, 3, CREATED_AT));

        assertTrue(id > 0);
        Optional<Conflict> loaded = tx(() -> conflictDao.findById(id));
        assertEquals(Optional.of(conflict), loaded);
        assertEquals(12, loaded.orElseThrow().extraDelayMinutes());
    }

    @Test
    void conflictStoresTheCapacityAndTheExtraDelay() {
        long runId = insertRun();
        long id = tx(() -> conflictDao.insert(atPredeal(25, 37), runId, 3, CREATED_AT));

        assertEquals(3, count("SELECT capacity FROM conflict WHERE id = " + id));
        assertEquals(12, count("SELECT extra_delay_min FROM conflict WHERE id = " + id));
        assertEquals(CREATED_AT, tx(() -> {
            try (var st = db.connection().createStatement();
                 var rs = st.executeQuery("SELECT detected_at FROM conflict WHERE id = " + id)) {
                rs.next();
                return rs.getString(1);
            }
        }));
    }

    @Test
    void findByIdReturnsEmptyWhenMissing() {
        assertEquals(Optional.empty(), tx(() -> conflictDao.findById(999L)));
    }

    @Test
    void findByDateReturnsOnlyThatDaysConflictsInInsertionOrder() {
        long runId = insertRun();
        Conflict first = atPredeal(25, 37);
        Conflict second = new Conflict("BUC", "IR1621", DAY, 3, DayTime.of(10, 30), DayTime.of(10, 41));
        tx(() -> {
            conflictDao.insert(first, runId, 3, CREATED_AT);
            conflictDao.insert(second, runId, 8, CREATED_AT);
            return null;
        });

        assertEquals(List.of(first, second), tx(() -> conflictDao.findByDate(DAY)));
        assertTrue(tx(() -> conflictDao.findByDate(DAY.plusDays(1))).isEmpty());
    }

    @Test
    void findByRunIdReturnsTheConflictsOfThatRunOrderedBySeq() {
        long runId = insertRun();
        Conflict atBucharest = new Conflict("BUC", "IR1621", DAY, 3, DayTime.of(10, 30), DayTime.of(10, 41));
        Conflict atPredeal = atPredeal(25, 37);
        tx(() -> {
            conflictDao.insert(atBucharest, runId, 8, CREATED_AT);
            conflictDao.insert(atPredeal, runId, 3, CREATED_AT);
            return null;
        });

        assertEquals(List.of(atPredeal, atBucharest), tx(() -> conflictDao.findByRunId(runId)));
        assertTrue(tx(() -> conflictDao.findByRunId(999L)).isEmpty());
    }

    @Test
    void deleteRemovesTheConflictAndReturnsFalseWhenMissing() {
        long runId = insertRun();
        long id = tx(() -> conflictDao.insert(atPredeal(25, 37), runId, 3, CREATED_AT));

        assertTrue(tx(() -> conflictDao.delete(id)));
        assertEquals(Optional.empty(), tx(() -> conflictDao.findById(id)));
        assertFalse(tx(() -> conflictDao.delete(id)));
    }

    @Test
    void conflictForAnUnknownRunIsRejected() {
        Conflict conflict = atPredeal(25, 37);

        assertThrows(DatabaseException.class, () -> tx(() -> conflictDao.insert(conflict, 999L, 3, CREATED_AT)));
        assertEquals(0, count("SELECT COUNT(*) FROM conflict"));
    }

    @Test
    void conflictAtAnUnknownStationIsRejected() {
        long runId = insertRun();
        Conflict conflict = new Conflict("NOPE", "IR1621", DAY, 2, DayTime.of(8, 25), DayTime.of(8, 37));

        assertThrows(DatabaseException.class, () -> tx(() -> conflictDao.insert(conflict, runId, 3, CREATED_AT)));
        assertEquals(0, count("SELECT COUNT(*) FROM conflict"));
    }

    @Test
    void capacityBelowOneIsRejected() {
        long runId = insertRun();
        Conflict conflict = atPredeal(25, 37);

        assertThrows(DatabaseException.class, () -> tx(() -> conflictDao.insert(conflict, runId, 0, CREATED_AT)));
    }

    @Test
    void deletingTheRunDeletesItsConflicts() {
        long runId = insertRun();
        tx(() -> conflictDao.insert(atPredeal(25, 37), runId, 3, CREATED_AT));

        assertTrue(tx(() -> runDao.delete(runId)));
        assertEquals(0, count("SELECT COUNT(*) FROM conflict"));
    }

    @Test
    void stationWithConflictsCannotBeDeleted() {
        long runId = insertRun();
        tx(() -> conflictDao.insert(atPredeal(25, 37), runId, 3, CREATED_AT));
        // PRE este și în traseul trenului, deci ștergerea e oprită oricum; verificăm că gara rămâne.
        assertThrows(DatabaseException.class, () -> tx(() -> stationDao.delete("PRE")));
        assertTrue(tx(() -> stationDao.findById("PRE")).isPresent());
    }
}