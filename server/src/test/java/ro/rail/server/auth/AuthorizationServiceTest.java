package ro.rail.server.auth;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.EnumSet;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;
import ro.rail.common.model.Role;
import ro.rail.common.model.User;
import ro.rail.common.protocol.ErrorCode;
import ro.rail.common.protocol.Operation;
import ro.rail.server.command.CommandException;

class AuthorizationServiceTest {

    private final AuthorizationService authz = new AuthorizationService();

    private static Session session(Role role) {
        return new Session("tok-" + role, 1, "user-" + role, role);
    }

    @Test
    void adminHasEveryPermission() {
        assertEquals(EnumSet.allOf(Permission.class), authz.permissionsOf(Role.ADMIN));
    }

    @Test
    void operatorViewsEntersDelaysAndGeneratesReportsButDoesNotEditOrManage() {
        assertEquals(EnumSet.of(Permission.VIEW_NETWORK, Permission.ENTER_DELAY, Permission.GENERATE_REPORTS),
                authz.permissionsOf(Role.OPERATOR));
        assertFalse(authz.isAllowed(Role.OPERATOR, Permission.EDIT_NETWORK));
        assertFalse(authz.isAllowed(Role.OPERATOR, Permission.MANAGE_USERS));
    }

    @Test
    void viewerOnlyViewsAndGeneratesReports() {
        assertEquals(EnumSet.of(Permission.VIEW_NETWORK, Permission.GENERATE_REPORTS),
                authz.permissionsOf(Role.VIEWER));
        assertFalse(authz.isAllowed(Role.VIEWER, Permission.ENTER_DELAY));
    }

    @Test
    void permissionSetsCannotBeModifiedFromOutside() {
        Set<Permission> viewer = authz.permissionsOf(Role.VIEWER);

        assertThrows(UnsupportedOperationException.class, () -> viewer.add(Permission.MANAGE_USERS));
        assertFalse(authz.isAllowed(Role.VIEWER, Permission.MANAGE_USERS));
    }

    @Test
    void requirePassesWhenTheRoleHasThePermission() {
        assertDoesNotThrow(() -> authz.require(session(Role.OPERATOR), Permission.ENTER_DELAY));
        assertDoesNotThrow(() -> authz.require(session(Role.ADMIN), Permission.MANAGE_USERS));
    }

    @Test
    void requireThrowsForbiddenWhenThePermissionIsMissing() {
        CommandException e = assertThrows(CommandException.class,
                () -> authz.require(session(Role.VIEWER), Permission.ENTER_DELAY));

        assertEquals(ErrorCode.FORBIDDEN, e.code());
        assertTrue(e.getMessage().contains("VIEWER"));
        assertTrue(e.getMessage().contains("ENTER_DELAY"));
    }

    @Test
    void requireWithoutASessionIsAuthRequired() {
        CommandException e = assertThrows(CommandException.class,
                () -> authz.require(null, Permission.VIEW_NETWORK));

        assertEquals(ErrorCode.AUTH_REQUIRED, e.code());
        assertFalse(authz.has(null, Permission.VIEW_NETWORK));
    }

    @Test
    void everyOperationHasADecidedPermissionAndOnlyLoginAndLogoutHaveNone() {
        for (Operation op : Operation.values()) {
            Optional<Permission> p = AuthorizationService.requiredPermission(op);
            if (op == Operation.LOGIN || op == Operation.LOGOUT) {
                assertTrue(p.isEmpty(), op + " nu cere permisiune");
            } else {
                assertTrue(p.isPresent(), op + " trebuie să ceară o permisiune");
            }
        }
    }

    @Test
    void specificOperationsRequireTheExpectedPermission() {
        assertEquals(Optional.of(Permission.ENTER_DELAY), AuthorizationService.requiredPermission(Operation.ADD_DELAY));
        assertEquals(Optional.of(Permission.EDIT_NETWORK), AuthorizationService.requiredPermission(Operation.DELETE_STATION));
        assertEquals(Optional.of(Permission.EDIT_NETWORK), AuthorizationService.requiredPermission(Operation.UPDATE_TRAIN));
        assertEquals(Optional.of(Permission.EDIT_NETWORK), AuthorizationService.requiredPermission(Operation.ADVANCE_DAY));
        assertEquals(Optional.of(Permission.MANAGE_USERS), AuthorizationService.requiredPermission(Operation.CREATE_USER));
        assertEquals(Optional.of(Permission.MANAGE_USERS), AuthorizationService.requiredPermission(Operation.LIST_USERS));
        assertEquals(Optional.of(Permission.VIEW_NETWORK), AuthorizationService.requiredPermission(Operation.GET_SCHEDULE));
        assertEquals(Optional.of(Permission.GENERATE_REPORTS), AuthorizationService.requiredPermission(Operation.GENERATE_REPORT));
    }

    @Test
    void viewerCanRunOnlyReadAndReportOperations() {
        Set<Operation> allowed = EnumSet.noneOf(Operation.class);
        for (Operation op : Operation.values()) {
            try {
                authz.authorize(session(Role.VIEWER), op);
                allowed.add(op);
            } catch (CommandException e) {
                assertEquals(ErrorCode.FORBIDDEN, e.code());
            }
        }

        assertEquals(EnumSet.of(Operation.LOGIN, Operation.LOGOUT,
                Operation.LIST_STATIONS, Operation.GET_STATION, Operation.LIST_TRAINS, Operation.GET_TRAIN,
                Operation.GET_ROUTE, Operation.GET_SCHEDULE, Operation.LIST_CONFLICTS, Operation.GET_OCCUPANCY,
                Operation.GENERATE_REPORT), allowed);
    }

    @Test
    void operatorCanEnterDelaysButNotEditTheNetworkOrManageUsers() {
        Session operator = session(Role.OPERATOR);

        assertDoesNotThrow(() -> authz.authorize(operator, Operation.ADD_DELAY));
        for (Operation op : new Operation[] {Operation.CREATE_STATION, Operation.DELETE_TRAIN,
                Operation.ADVANCE_DAY, Operation.CREATE_USER, Operation.UPDATE_USER, Operation.LIST_USERS}) {
            CommandException e = assertThrows(CommandException.class, () -> authz.authorize(operator, op), op.name());
            assertEquals(ErrorCode.FORBIDDEN, e.code());
        }
    }

    @Test
    void adminCanRunEveryOperation() {
        Session admin = session(Role.ADMIN);

        for (Operation op : Operation.values()) {
            assertDoesNotThrow(() -> authz.authorize(admin, op), op.name());
        }
    }

    @Test
    void authorizeWithoutASessionIsAuthRequiredEvenForOperationsWithoutPermission() {
        for (Operation op : Operation.values()) {
            CommandException e = assertThrows(CommandException.class, () -> authz.authorize(null, op), op.name());
            assertEquals(ErrorCode.AUTH_REQUIRED, e.code());
        }
    }

    @Test
    void sessionKeepsTheIdentityOfTheUserButNotThePasswordHash() {
        User user = new User(7, "maria", "pbkdf2$abc", Role.OPERATOR, true, "2026-12-01T10:00:00Z");

        Session s = Session.of("tok-1", user);

        assertEquals("tok-1", s.token());
        assertEquals(7, s.userId());
        assertEquals("maria", s.username());
        assertEquals(Role.OPERATOR, s.role());
        assertFalse(s.toString().contains("pbkdf2"));
    }

    @Test
    void sessionRejectsEmptyFields() {
        assertThrows(IllegalArgumentException.class, () -> new Session(" ", 1, "maria", Role.VIEWER));
        assertThrows(IllegalArgumentException.class, () -> new Session("tok", 1, "", Role.VIEWER));
        assertThrows(NullPointerException.class, () -> new Session("tok", 1, "maria", null));
    }
}