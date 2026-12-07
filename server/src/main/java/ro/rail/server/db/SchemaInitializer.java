package ro.rail.server.db;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;

/**
 * Creează schema SQL dacă lipsește. Rulează {@code /db/schema.sql} într-o singură tranzacție;
 * instrucțiunile folosesc {@code IF NOT EXISTS}, deci apelul repetat nu modifică nimic
 * și nu șterge date.
 */
public final class SchemaInitializer {

    public static final int SCHEMA_VERSION = 1;
    static final String SCHEMA_RESOURCE = "/db/schema.sql";

    private final Database database;

    public SchemaInitializer(Database database) {
        this.database = database;
    }

    /** Creează tabelele și indexurile care lipsesc și înscrie {@code schema_version} în {@code app_meta}. */
    public void ensureSchema() {
        List<String> statements = splitStatements(readSchema());
        database.inTransaction(() -> {
            try (Statement st = database.connection().createStatement()) {
                for (String sql : statements) {
                    st.execute(sql);
                }
            }
            try (PreparedStatement ps = database.connection().prepareStatement(
                    "INSERT OR IGNORE INTO app_meta (key, value) VALUES ('schema_version', ?)")) {
                ps.setString(1, String.valueOf(SCHEMA_VERSION));
                ps.executeUpdate();
            } catch (SQLException e) {
                throw new DatabaseException("Nu s-a putut înscrie versiunea schemei", e);
            }
            return null;
        });
    }

    private static String readSchema() {
        try (InputStream in = SchemaInitializer.class.getResourceAsStream(SCHEMA_RESOURCE)) {
            if (in == null) {
                throw new IllegalStateException("Lipsește resursa " + SCHEMA_RESOURCE);
            }
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new IllegalStateException("Nu s-a putut citi " + SCHEMA_RESOURCE, e);
        }
    }

    /**
     * Împarte scriptul în instrucțiuni separate prin ';'. Liniile care încep cu "--" sunt comentarii.
     * Scriptul nu are ';' în interiorul textelor sau al comentariilor.
     */
    static List<String> splitStatements(String script) {
        StringBuilder withoutComments = new StringBuilder();
        for (String line : script.split("\\R")) {
            if (!line.strip().startsWith("--")) {
                withoutComments.append(line).append('\n');
            }
        }
        List<String> statements = new ArrayList<>();
        for (String part : withoutComments.toString().split(";")) {
            String sql = part.strip();
            if (!sql.isEmpty()) {
                statements.add(sql);
            }
        }
        return statements;
    }
}