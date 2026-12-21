package ro.rail.server.importer;

/** Cum se importă: {@code --init} (doar pe bază goală) sau {@code --reset} (șterge și reimportă). */
public enum ImportMode {
    INIT,
    RESET
}