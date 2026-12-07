-- Schema bazei de date a simulatorului feroviar (SQLite), conform documentului de proiectare.
-- Orele sunt INTEGER (minute de la 00:00, 0-1439), datele calendaristice sunt text ISO (2026-11-16).
-- Cheile externe sunt active doar daca fiecare conexiune ruleaza PRAGMA foreign_keys = ON (vezi Database).

CREATE TABLE IF NOT EXISTS station (
                                       id        TEXT PRIMARY KEY,
                                       name      TEXT NOT NULL UNIQUE,
                                       platforms INTEGER NOT NULL CHECK (platforms >= 1)
    );

CREATE TABLE IF NOT EXISTS train (
                                     id   TEXT PRIMARY KEY,
                                     name TEXT
);

CREATE TABLE IF NOT EXISTS route_stop (
                                          train_id          TEXT NOT NULL REFERENCES train (id) ON DELETE CASCADE,
    seq               INTEGER NOT NULL CHECK (seq >= 1),
    station_id        TEXT NOT NULL REFERENCES station (id) ON DELETE RESTRICT,
    planned_arrival   INTEGER CHECK (planned_arrival BETWEEN 0 AND 1439),
    planned_departure INTEGER CHECK (planned_departure BETWEEN 0 AND 1439),
    PRIMARY KEY (train_id, seq),
    UNIQUE (train_id, station_id),
    CHECK (planned_arrival IS NULL OR planned_departure IS NULL OR planned_arrival <= planned_departure),
    CHECK (planned_arrival IS NOT NULL OR planned_departure IS NOT NULL)
    );

CREATE TABLE IF NOT EXISTS app_user (
                                        id            INTEGER PRIMARY KEY AUTOINCREMENT,
                                        username      TEXT NOT NULL UNIQUE,
                                        password_hash TEXT NOT NULL,
                                        role          TEXT NOT NULL CHECK (role IN ('ADMIN', 'OPERATOR', 'VIEWER')),
    active        INTEGER NOT NULL DEFAULT 1 CHECK (active IN (0, 1)),
    created_at    TEXT NOT NULL
    );

CREATE TABLE IF NOT EXISTS train_run (
                                         id           INTEGER PRIMARY KEY AUTOINCREMENT,
                                         train_id     TEXT NOT NULL REFERENCES train (id) ON DELETE CASCADE,
    service_date TEXT NOT NULL,
    UNIQUE (train_id, service_date)
    );

CREATE TABLE IF NOT EXISTS run_stop (
                                        run_id           INTEGER NOT NULL REFERENCES train_run (id) ON DELETE CASCADE,
    seq              INTEGER NOT NULL CHECK (seq >= 1),
    delay_min        INTEGER NOT NULL DEFAULT 0 CHECK (delay_min >= 0),
    actual_arrival   INTEGER CHECK (actual_arrival BETWEEN 0 AND 1439),
    actual_departure INTEGER CHECK (actual_departure BETWEEN 0 AND 1439),
    line_no          INTEGER CHECK (line_no >= 1),
    PRIMARY KEY (run_id, seq)
    );

CREATE TABLE IF NOT EXISTS conflict (
                                        id              INTEGER PRIMARY KEY AUTOINCREMENT,
                                        service_date    TEXT NOT NULL,
                                        station_id      TEXT NOT NULL REFERENCES station (id) ON DELETE RESTRICT,
    run_id          INTEGER NOT NULL REFERENCES train_run (id) ON DELETE CASCADE,
    seq             INTEGER NOT NULL,
    capacity        INTEGER NOT NULL CHECK (capacity >= 1),
    wanted_arrival  INTEGER NOT NULL CHECK (wanted_arrival BETWEEN 0 AND 1439),
    granted_arrival INTEGER NOT NULL CHECK (granted_arrival BETWEEN 0 AND 1439),
    extra_delay_min INTEGER NOT NULL CHECK (extra_delay_min > 0),
    detected_at     TEXT NOT NULL,
    CHECK (granted_arrival = wanted_arrival + extra_delay_min)
    );

CREATE TABLE IF NOT EXISTS delay_event (
                                           id          INTEGER PRIMARY KEY AUTOINCREMENT,
                                           run_id      INTEGER NOT NULL REFERENCES train_run (id) ON DELETE CASCADE,
    seq         INTEGER NOT NULL,
    minutes     INTEGER NOT NULL CHECK (minutes > 0),
    kind        TEXT NOT NULL CHECK (kind IN ('MANUAL', 'CONFLICT')),
    user_id     INTEGER REFERENCES app_user (id) ON DELETE RESTRICT,
    conflict_id INTEGER REFERENCES conflict (id) ON DELETE SET NULL,
    created_at  TEXT NOT NULL
    );

CREATE TABLE IF NOT EXISTS app_meta (
                                        key   TEXT PRIMARY KEY,
                                        value TEXT NOT NULL
);

CREATE INDEX IF NOT EXISTS idx_run_stop_run      ON run_stop (run_id);
CREATE INDEX IF NOT EXISTS idx_conflict_date     ON conflict (service_date);
CREATE INDEX IF NOT EXISTS idx_delay_event_run   ON delay_event (run_id);
CREATE INDEX IF NOT EXISTS idx_train_run_date    ON train_run (service_date);