package ro.rail.server.auth;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import ro.rail.common.model.Role;
import ro.rail.common.model.User;
import ro.rail.common.protocol.ErrorCode;
import ro.rail.server.command.CommandException;

/** Regulile din UserService care nu pot fi atinse prin handlere (ultimul administrator, sesiuni). */
class UserServiceTest {

    private InMemoryUserDao dao;
    private SessionManager sessions;
    private UserService service;
    private long adminId;
    private long operatorId;

    @BeforeEach
    void setUp() {
        dao = new InMemoryUserDao();
        sessions = new SessionManager();
        PasswordHasher hasher = new PasswordHasher(1000);
        adminId = dao.insert(User.newUser("admin1", hasher.hash("Admin#123"), Role.ADMIN)).id();
        operatorId = dao.insert(User.newUser("operator1", hasher.hash("Operator#1"), Role.OPERATOR)).id();
        service = new UserService(InMemoryUserDao.transactor(), dao, hasher, sessions);
    }

    private CommandException validation(Runnable action) {
        CommandException e = assertThrows(CommandException.class, action::run);
        assertEquals(ErrorCode.VALIDATION, e.code());
        return e;
    }

    @Test
    void theLastActiveAdminCannotBeDeactivatedEvenByAnotherActor() {
        validation(() -> service.updateUser(operatorId, adminId, null, false, null));
        validation(() -> service.updateUser(operatorId, adminId, Role.VIEWER, null, null));

        User admin = dao.findById(adminId).orElseThrow();
        assertEquals(Role.ADMIN, admin.role());
        assertTrue(admin.active());
    }

    @Test
    void withASecondAdminTheFirstCanBeDemoted() {
        long second = service.createUser("admin2", "Admin#456", Role.ADMIN).id();

        service.updateUser(second, adminId, Role.OPERATOR, null, null);

        assertEquals(Role.OPERATOR, dao.findById(adminId).orElseThrow().role());
        // acum al doilea e singurul administrator activ
        validation(() -> service.updateUser(operatorId, second, null, false, null));
    }

    @Test
    void changesEndTheTargetsSessionsButNotTheActors() {
        Session targetSession = sessions.create(dao.findById(operatorId).orElseThrow());
        Session actorSession = sessions.create(dao.findById(adminId).orElseThrow());

        service.updateUser(adminId, operatorId, null, false, null);

        assertTrue(sessions.find(targetSession.token()).isEmpty());
        assertTrue(sessions.find(actorSession.token()).isPresent());
    }

    @Test
    void anUpdateThatChangesNothingRelevantKeepsTheSession() {
        Session targetSession = sessions.create(dao.findById(operatorId).orElseThrow());

        service.updateUser(adminId, operatorId, Role.OPERATOR, true, null); // aceleași valori

        assertTrue(sessions.find(targetSession.token()).isPresent());
    }

    @Test
    void listIsOrderedById() {
        service.createUser("zeta.user", "Parola#123", Role.VIEWER);
        service.createUser("alfa.user", "Parola#123", Role.VIEWER);

        List<Long> ids = service.listUsers().stream().map(User::id).toList();

        assertEquals(ids.stream().sorted().toList(), ids);
        assertEquals(4, ids.size());
    }
}