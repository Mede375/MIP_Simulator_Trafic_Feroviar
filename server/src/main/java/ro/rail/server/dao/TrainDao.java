package ro.rail.server.dao;

import java.util.List;
import java.util.Optional;
import ro.rail.common.model.Train;

/**
 * Acces la datele trenurilor și traseelor lor planificate ({@code train} și {@code route_stop}).
 * Metodele se apelează în interiorul {@code Database.inTransaction(...)}.
 * Erorile SQL se întorc ca {@code DatabaseException}.
 */
public interface TrainDao {

    Optional<Train> findById(String id);

    List<Train> findAll();

    /** @throws ro.rail.server.db.DatabaseException dacă id-ul există deja sau apare o eroare SQL */
    void insert(Train train);

    /** @return true dacă trenul exista și a fost actualizat */
    boolean update(Train train);

    /** @return true dacă trenul exista și a fost șters */
    boolean delete(String id);
}