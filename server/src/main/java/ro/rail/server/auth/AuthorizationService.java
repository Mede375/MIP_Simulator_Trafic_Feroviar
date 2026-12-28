package ro.rail.server.auth;

import java.util.Collections;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import ro.rail.common.model.Role;
import ro.rail.common.protocol.ErrorCode;
import ro.rail.common.protocol.Operation;
import ro.rail.server.command.CommandException;

/**
 * Verificarea permisiunilor, pe server, la fiecare operație protejată.
 *
 * <p>Matricea rol → permisiuni este în cod:
 * <pre>
 *                 VIEW_NETWORK  ENTER_DELAY  EDIT_NETWORK  MANAGE_USERS  GENERATE_REPORTS
 *   ADMIN              da           da           da            da              da
 *   OPERATOR           da           da           -             -               da
 *   VIEWER             da           -            -             -               da
 * </pre>
 * {@link #requiredPermission(Operation)} spune ce permisiune cere fiecare operație; {@code switch}-ul
 * exhaustiv din spate nu compilează dacă se adaugă o operație nouă fără să se decidă permisiunea ei.
 *
 * <p>Clasa e imuabilă, deci sigură la acces concurent.
 */
public final class AuthorizationService {

    private final Map<Role, Set<Permission>> matrix;

    public AuthorizationService() {
        EnumMap<Role, Set<Permission>> m = new EnumMap<>(Role.class);
        m.put(Role.ADMIN, unmodifiable(EnumSet.allOf(Permission.class)));
        m.put(Role.OPERATOR, unmodifiable(EnumSet.of(
                Permission.VIEW_NETWORK, Permission.ENTER_DELAY, Permission.GENERATE_REPORTS)));
        m.put(Role.VIEWER, unmodifiable(EnumSet.of(
                Permission.VIEW_NETWORK, Permission.GENERATE_REPORTS)));
        this.matrix = Collections.unmodifiableMap(m);
    }

    private static Set<Permission> unmodifiable(EnumSet<Permission> set) {
        return Collections.unmodifiableSet(set);
    }

    /** Permisiunile unui rol (mulțime nemodificabilă). */
    public Set<Permission> permissionsOf(Role role) {
        return matrix.get(Objects.requireNonNull(role, "role"));
    }

    public boolean isAllowed(Role role, Permission permission) {
        return permissionsOf(role).contains(Objects.requireNonNull(permission, "permission"));
    }

    public boolean has(Session session, Permission permission) {
        return session != null && isAllowed(session.role(), permission);
    }

    /**
     * @throws CommandException {@code AUTH_REQUIRED} dacă nu există sesiune, {@code FORBIDDEN} dacă rolul
     *                          sesiunii nu are permisiunea
     */
    public void require(Session session, Permission permission) {
        Objects.requireNonNull(permission, "permission");
        if (session == null) {
            throw new CommandException(ErrorCode.AUTH_REQUIRED, "Autentificați-vă mai întâi");
        }
        if (!isAllowed(session.role(), permission)) {
            throw new CommandException(ErrorCode.FORBIDDEN,
                    "Rolul " + session.role() + " nu are permisiunea " + permission);
        }
    }

    /** Verifică permisiunea cerută de operație (dacă cere vreuna). */
    public void authorize(Session session, Operation operation) {
        Optional<Permission> required = requiredPermission(operation);
        if (required.isPresent()) {
            require(session, required.get());
        } else if (session == null) {
            throw new CommandException(ErrorCode.AUTH_REQUIRED, "Autentificați-vă mai întâi");
        }
    }

    /** Permisiunea cerută de operație; gol pentru LOGIN și LOGOUT (cer doar sesiune, respectiv nimic). */
    public static Optional<Permission> requiredPermission(Operation operation) {
        return Optional.ofNullable(permissionFor(Objects.requireNonNull(operation, "operation")));
    }

    private static Permission permissionFor(Operation operation) {
        return switch (operation) {
            case LOGIN, LOGOUT -> null;
            case LIST_STATIONS, GET_STATION, LIST_TRAINS, GET_TRAIN, GET_ROUTE,
                 GET_SCHEDULE, LIST_CONFLICTS, GET_OCCUPANCY -> Permission.VIEW_NETWORK;
            case CREATE_STATION, UPDATE_STATION, DELETE_STATION,
                 CREATE_TRAIN, UPDATE_TRAIN, DELETE_TRAIN, ADVANCE_DAY -> Permission.EDIT_NETWORK;
            case LIST_USERS, CREATE_USER, UPDATE_USER -> Permission.MANAGE_USERS;
            case ADD_DELAY -> Permission.ENTER_DELAY;
            case GENERATE_REPORT -> Permission.GENERATE_REPORTS;
        };
    }
}