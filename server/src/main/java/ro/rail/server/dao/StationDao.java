package ro.rail.server.dao;

import java.util.List;
import java.util.Optional;
import ro.rail.common.model.Station;

/**
 * Acces la datele gărilor. Metodele se apelează în interiorul {@code Database.inTransaction(...)}.
 * Erorile SQL se întorc ca {@code DatabaseException}.
 */
public interface StationDao {

    Optional<Station> findById(String id);

    List<Station> findAll();

    /** @throws ro.rail.server.db.DatabaseException dacă id-ul sau numele există deja */
    void insert(Station station);

    /** @return true dacă gara exista și a fost modificată */
    boolean update(Station station);

    /** @return true dacă gara exista și a fost ștearsă */
    boolean delete(String id);
}