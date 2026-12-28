package ro.rail.server.dao;

import java.util.Optional;

/** Acces la tabela {@code app_meta} (perechi cheie-valoare: schema_version, initialized_at, current_service_date). */
public interface AppMetaDao {

    Optional<String> get(String key);

    /** Inserează sau înlocuiește valoarea cheii. */
    void put(String key, String value);
}