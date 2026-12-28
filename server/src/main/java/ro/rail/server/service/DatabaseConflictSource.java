package ro.rail.server.service;

import java.time.LocalDate;
import java.util.List;
import java.util.Objects;
import ro.rail.common.model.Conflict;
import ro.rail.server.dao.ConflictDao;
import ro.rail.server.dao.JdbcConflictDao;
import ro.rail.server.db.Database;

/** {@link ConflictSource} peste SQLite: citește tabela {@code conflict} într-o tranzacție de citire. */
public final class DatabaseConflictSource implements ConflictSource {

    private final Database database;
    private final ConflictDao conflictDao;

    public DatabaseConflictSource(Database database) {
        this(database, new JdbcConflictDao(database));
    }

    public DatabaseConflictSource(Database database, ConflictDao conflictDao) {
        this.database = Objects.requireNonNull(database, "database");
        this.conflictDao = Objects.requireNonNull(conflictDao, "conflictDao");
    }

    @Override
    public List<Conflict> conflictsOn(LocalDate date) {
        Objects.requireNonNull(date, "date");
        return List.copyOf(database.inTransaction(() -> conflictDao.findByDate(date)));
    }
}