package ro.rail.common.protocol;

/** Operațiile protocolului client–server. Numele din JSON este chiar numele constantei. */
public enum Operation {
    LOGIN,
    LOGOUT,

    LIST_STATIONS,
    GET_STATION,
    CREATE_STATION,
    UPDATE_STATION,
    DELETE_STATION,

    LIST_TRAINS,
    GET_TRAIN,
    GET_ROUTE,
    CREATE_TRAIN,
    UPDATE_TRAIN,
    DELETE_TRAIN,

    LIST_USERS,
    CREATE_USER,
    UPDATE_USER,

    GET_SCHEDULE,
    ADD_DELAY,
    LIST_CONFLICTS,
    GET_OCCUPANCY,
    ADVANCE_DAY,
    GENERATE_REPORT;

    /**
     * @throws IllegalArgumentException dacă textul nu este numele unei operații (nici după trim / majuscule)
     */
    public static Operation fromString(String text) {
        if (text == null || text.isBlank()) {
            throw new IllegalArgumentException("Operația lipsește");
        }
        try {
            return valueOf(text.trim().toUpperCase());
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("Operație necunoscută: " + text);
        }
    }
}