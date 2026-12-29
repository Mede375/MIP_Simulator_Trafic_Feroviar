package ro.rail.server.report;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;

class ReportFormatTest {

    @Test
    void extensionsMatchTheFormats() {
        assertEquals("md", ReportFormat.MARKDOWN.extension());
        assertEquals("pdf", ReportFormat.PDF.extension());
    }

    @Test
    void parseAcceptsNamesAndTheMdShortcutInAnyCase() {
        assertEquals(ReportFormat.MARKDOWN, ReportFormat.parse("markdown"));
        assertEquals(ReportFormat.MARKDOWN, ReportFormat.parse(" MD "));
        assertEquals(ReportFormat.PDF, ReportFormat.parse("Pdf"));
    }

    @Test
    void parseRefusesMissingOrUnknownFormats() {
        assertThrows(IllegalArgumentException.class, () -> ReportFormat.parse(null));
        assertThrows(IllegalArgumentException.class, () -> ReportFormat.parse(""));
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class, () -> ReportFormat.parse("docx"));
        assertEquals("Format necunoscut: \"docx\" (se acceptă MARKDOWN sau PDF)", e.getMessage());
    }
}