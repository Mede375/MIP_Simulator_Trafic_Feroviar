package ro.rail.common.model;

/**
 * Gară cu un număr fix de linii. Număr de linii = câte trenuri pot fi simultan în gară.
 */
public record Station(String id, String name, int lineCount) {

    public Station {
        if (id == null || id.isBlank()) {
            throw new IllegalArgumentException("Id-ul gării trebuie să fie pozitiv, primit: " + id);
        }
        if (name == null || name.isBlank()) {
            throw new IllegalArgumentException("Numele gării nu poate fi gol");
        }
        if (lineCount < 1) {
            throw new IllegalArgumentException("Gara trebuie să aibă cel puțin o linie, primit: " + lineCount);
        }
        name = name.trim();
    }
}