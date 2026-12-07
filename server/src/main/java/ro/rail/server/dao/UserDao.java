package ro.rail.server.dao;

import java.util.List;
import java.util.Optional;
import ro.rail.common.model.Role;
import ro.rail.common.model.User;

/**
 * Acces la datele utilizatorilor ({@code app_user}).
 * Metodele se apelează în interiorul {@code Database.inTransaction(...)}.
 * Erorile SQL se întorc ca {@code DatabaseException}.
 */
public interface UserDao {

    Optional<User> findById(long id);

    Optional<User> findByUsername(String username);

    List<User> findAll();

    /**
     * Inserează utilizatorul și întoarce instanța cu {@code id}-ul generat de baza de date.
     *
     * @throws ro.rail.server.db.DatabaseException dacă username-ul există deja sau apare o eroare SQL
     */
    User insert(User user);

    /** @return true dacă utilizatorul exista și a fost actualizat */
    boolean update(User user);

    /** Actualizează doar rolul utilizatorului. */
    boolean updateRole(long id, Role role);

    /** Activează sau dezactivează utilizatorul (recomandat în locul ștergerii). */
    boolean setActive(long id, boolean active);

    /**
     * Șterge utilizatorul dacă nu are istoric blocat de chei externe (ex. întârzieri introduse).
     *
     * @throws ro.rail.server.db.DatabaseException dacă ștergerea este blocată de constrângeri SQL
     */
    boolean delete(long id);
}