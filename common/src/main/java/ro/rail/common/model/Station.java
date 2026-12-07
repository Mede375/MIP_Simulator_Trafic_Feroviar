package ro.rail.common.model;

/**
 * Gară. Id-ul este text (de exemplu "BRV"), iar {@code platforms} este numărul de linii,
 * adică capacitatea gării: câte trenuri pot fi simultan în gară.
 */
public record Station(String id, String name, int platforms) {

    public Station {
        if (id == null || id.isBlank()) {
            throw new IllegalArgumentException("Id-ul gării nu poate fi gol");
        }
        if (name == null || name.isBlank()) {
            throw new IllegalArgumentException("Numele gării nu poate fi gol");
        }
        if (platforms < 1) {
            throw new IllegalArgumentException("Gara trebuie să aibă cel puțin o linie, primit: " + platforms);
        }
        id = id.trim();
        name = name.trim();
    }

    /** Capacitatea gării, adică numărul de linii. */
    public int capacity() {
        return platforms;
    }
}