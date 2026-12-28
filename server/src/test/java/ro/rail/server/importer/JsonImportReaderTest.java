package ro.rail.server.importer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import ro.rail.server.importer.ImportBundle.StationData;

class JsonImportReaderTest {

    private final JsonImportReader reader = new JsonImportReader();

    private static final String VALID = """
            {
              "stations": [
                { "id": "BRV", "name": "Brașov", "platforms": 4 },
                { "id": "BUC", "name": "București Nord", "platforms": 8 }
              ],
              "trains": [
                { "id": "IR1621", "name": "Intercity", "stops": [
                    { "station": "BRV", "arrival": null, "departure": "08:00" },
                    { "station": "BUC", "arrival": "10:30" }
                ] }
              ]
            }
            """;

    @Test
    void readsAValidFile() {
        ImportBundle bundle = reader.readString(VALID);

        assertEquals(2, bundle.stations().size());
        assertEquals(new StationData("BRV", "Brașov", 4), bundle.stations().get(0));
        assertEquals("IR1621", bundle.trains().get(0).id());
        assertEquals(2, bundle.trains().get(0).stops().size());
        assertNull(bundle.trains().get(0).stops().get(0).arrival());
        assertEquals("10:30", bundle.trains().get(0).stops().get(1).arrival());
        assertNull(bundle.trains().get(0).stops().get(1).departure());
        assertTrue(new DataValidator().validate(bundle).isEmpty());
    }

    @Test
    void invalidJsonIsRejectedWithAClearMessage() {
        ImportException e = assertThrows(ImportException.class, () -> reader.readString("{ \"stations\": [ "));
        assertTrue(e.getMessage().contains("JSON invalid"));
    }

    @Test
    void rootMustBeAnObject() {
        assertThrows(ImportException.class, () -> reader.readString("[1, 2]"));
        assertThrows(ImportException.class, () -> reader.readString(""));
    }

    @Test
    void missingListsAreReported() {
        ImportException e = assertThrows(ImportException.class, () -> reader.readString("{}"));
        assertEquals(2, e.errors().size());
    }

    @Test
    void wrongFieldTypesAreReportedTogether() {
        String json = """
                { "stations": [ { "id": 5, "name": "A", "platforms": "patru" },
                                { "id": "B", "name": "B", "platforms": 2.5 }, "nu-obiect" ],
                  "trains": [ { "id": "T1", "stops": [ { "station": "A", "departure": 800 } ] } ] }
                """;
        ImportException e = assertThrows(ImportException.class, () -> reader.readString(json));
        assertEquals(5, e.errors().size(), e.errors().toString());
    }

    @Test
    void missingOptionalOrRequiredFieldsBecomeNullForTheValidator() {
        String json = """
                { "stations": [ { "id": "A", "name": "A" } ], "trains": [] }
                """;
        ImportBundle bundle = reader.readString(json);
        assertNull(bundle.stations().get(0).platforms());
        assertEquals(1, new DataValidator().validate(bundle).size());
    }
}