package ro.rail.server.importer;

/** Câte obiecte a creat un import reușit. */
public record ImportResult(int stations, int trains, int runs) {
}