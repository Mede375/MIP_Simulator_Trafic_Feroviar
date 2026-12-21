package ro.rail.server.importer;

/**
 * O eroare găsită la validarea datelor de import.
 *
 * @param path    locul din fișier, ex. {@code trains[IR1621].stops[2].arrival}
 * @param message descrierea problemei, în română
 */
public record ValidationError(String path, String message) {

    @Override
    public String toString() {
        return path + ": " + message;
    }
}