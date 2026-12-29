package ro.rail.client.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;

class TextTableTest {

    @Test
    void columnsAreAlignedAndTheHeaderIsSeparated() {
        TextTable table = new TextTable("Cod", "Gară", "Linii").alignRight(2);
        table.add("BRV", "Brașov", 4);
        table.add("BUC", "București Nord", 8);

        String expected = """
                Cod  Gară            Linii
                ---  --------------  -----
                BRV  Brașov              4
                BUC  București Nord      8
                """;
        assertEquals(expected, table.render());
        assertEquals(2, table.rowCount());
    }

    @Test
    void emptyCellsShowADash() {
        TextTable table = new TextTable("A", "B").add("x", null);

        assertEquals("A  B\n-  -\nx  -\n", table.render());
    }

    @Test
    void anEmptyTableStillHasItsHeader() {
        assertEquals("Tren\n----\n", new TextTable("Tren").render());
    }

    @Test
    void trailingSpacesAreTrimmed() {
        String rendered = new TextTable("Nume", "Alt").add("a", "").render();

        for (String line : rendered.split("\n")) {
            assertEquals(line.stripTrailing(), line);
        }
    }

    @Test
    void aRowWithTheWrongNumberOfCellsIsRejected() {
        TextTable table = new TextTable("A", "B");

        assertThrows(IllegalArgumentException.class, () -> table.add("x"));
        assertThrows(IllegalArgumentException.class, () -> new TextTable());
    }
}