package ro.rail.server.auth;

import java.util.Map;

/**
 * Credențialele administratorului inițial, primite la pornirea serverului.
 *
 * <p>Sursele, în ordinea priorității: argumentele liniei de comandă ({@code --admin-user=NUME},
 * {@code --admin-password=PAROLA}, sau cu valoarea în argumentul următor), apoi variabilele de mediu
 * {@code RAIL_ADMIN_USER} și {@code RAIL_ADMIN_PASSWORD}. Variabilele de mediu sunt preferabile pentru
 * parolă, fiindcă argumentele apar în lista de procese. Alte argumente sunt ignorate (le tratează
 * {@code ServerMain}).
 *
 * <p>Parola nu apare niciodată în {@link #toString()}.
 */
public record AdminCredentials(String username, String password) {

    public static final String ARG_USER = "--admin-user";
    public static final String ARG_PASSWORD = "--admin-password";
    public static final String ENV_USER = "RAIL_ADMIN_USER";
    public static final String ENV_PASSWORD = "RAIL_ADMIN_PASSWORD";

    /** Nu s-a primit niciun parametru: serverul pornește fără să creeze sau să modifice vreun administrator. */
    public static AdminCredentials none() {
        return new AdminCredentials(null, null);
    }

    public static AdminCredentials fromArgs(String[] args, Map<String, String> env) {
        String user = null;
        String password = null;
        String[] a = args == null ? new String[0] : args;
        for (int i = 0; i < a.length; i++) {
            String arg = a[i];
            if (arg == null) {
                continue;
            }
            if (arg.startsWith(ARG_USER + "=")) {
                user = arg.substring(ARG_USER.length() + 1);
            } else if (arg.equals(ARG_USER) && i + 1 < a.length) {
                user = a[++i];
            } else if (arg.startsWith(ARG_PASSWORD + "=")) {
                password = arg.substring(ARG_PASSWORD.length() + 1);
            } else if (arg.equals(ARG_PASSWORD) && i + 1 < a.length) {
                password = a[++i];
            }
        }
        Map<String, String> e = env == null ? Map.of() : env;
        if (isEmpty(user)) {
            user = e.get(ENV_USER);
        }
        if (isEmpty(password)) {
            password = e.get(ENV_PASSWORD);
        }
        return new AdminCredentials(isEmpty(user) ? null : user, isEmpty(password) ? null : password);
    }

    /** Niciun parametru primit. */
    public boolean isAbsent() {
        return username == null && password == null;
    }

    private static boolean isEmpty(String s) {
        return s == null || s.isBlank();
    }

    @Override
    public String toString() {
        return "AdminCredentials[username=" + username + ", password=" + (password == null ? "null" : "***") + "]";
    }
}