package ro.rail.server.report;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

class SimplePdfTest {

    private static final float[] BLACK = {0f, 0f, 0f};

    @Test
    void theDocumentIsWellFormedWithAPageTreeAndAValidXref() {
        SimplePdf pdf = new SimplePdf();
        pdf.newPage();
        pdf.newPage();
        pdf.text(0, 40f, 700f, false, 10f, BLACK, "Salut");

        byte[] bytes = pdf.toBytes();

        PdfTestSupport.assertWellFormed(bytes);
        assertEquals(2, PdfTestSupport.pageCount(bytes));
        assertTrue(PdfTestSupport.raw(bytes).contains("/Count 2"));
    }

    @Test
    void aDocumentWithoutPagesStillGetsOne() {
        byte[] bytes = new SimplePdf().toBytes();

        PdfTestSupport.assertWellFormed(bytes);
        assertEquals(1, PdfTestSupport.pageCount(bytes));
    }

    @Test
    void textWidthUsesHelveticaMetrics() {
        assertEquals(3 * 667 * 11 / 1000f, SimplePdf.width("AAA", false, 11f), 1e-4);
        assertEquals(3 * 722 * 11 / 1000f, SimplePdf.width("AAA", true, 11f), 1e-4);
        assertEquals(0f, SimplePdf.width("", false, 10f), 1e-9);
    }

    @Test
    void accentedLettersHaveTheWidthOfTheirBaseLetter() {
        assertEquals(SimplePdf.width("a", false, 10f), SimplePdf.width("ă", false, 10f), 1e-4);
        assertEquals(SimplePdf.width("s", true, 10f), SimplePdf.width("ș", true, 10f), 1e-4);
        assertEquals(SimplePdf.width("T", false, 10f), SimplePdf.width("Ț", false, 10f), 1e-4);
        assertEquals(SimplePdf.width("a", false, 10f), SimplePdf.width("â", false, 10f), 1e-4);
        assertEquals(278 * 10 / 1000f, SimplePdf.width("î", false, 10f), 1e-4);
        assertEquals(278 * 10 / 1000f, SimplePdf.width("Î", false, 10f), 1e-4);
    }

    @Test
    void romanianLettersAreWrittenAsTheirBaseLetters() {
        assertArrayEquals("aAsStT".getBytes(java.nio.charset.StandardCharsets.ISO_8859_1),
                SimplePdf.encode("ăĂșȘțȚ"));
        assertArrayEquals("sStT".getBytes(java.nio.charset.StandardCharsets.ISO_8859_1),
                SimplePdf.encode("şŞţŢ")); // variantele vechi, cu sedilă
        assertEquals((byte) 0xEE, SimplePdf.encode("î")[0]);
        assertEquals((byte) 0xE2, SimplePdf.encode("â")[0]);
        assertEquals((byte) 0x96, SimplePdf.encode("–")[0]);
        assertEquals('?', SimplePdf.encode("€")[0]);
    }

    @Test
    void textWithRomanianLettersKeepsItsRealTextForCopyAndSearch() {
        SimplePdf pdf = new SimplePdf();
        pdf.newPage();
        pdf.text(0, 40f, 700f, false, 10f, BLACK, "Întârziere la destinație");
        pdf.text(0, 40f, 680f, false, 10f, BLACK, "Trenuri circulate");

        byte[] bytes = pdf.toBytes();

        assertEquals(List.of("Întârziere la destinație", "Trenuri circulate"), PdfTestSupport.texts(bytes));
        assertEquals(1, PdfTestSupport.count(bytes, "/ActualText"), "doar textul cu diacritice are ActualText");
    }

    @Test
    void theAccentsAreDrawnAsShapes() {
        SimplePdf pdf = new SimplePdf();
        pdf.newPage();
        pdf.text(0, 40f, 700f, false, 10f, BLACK, "ăș");

        String raw = PdfTestSupport.raw(pdf.toBytes());

        assertTrue(raw.contains(" c S\n"), "accentul breve (curbă)");
        assertTrue(raw.contains("f\nEMC"), "virgula de sub s (formă umplută)");
    }

    @Test
    void parenthesesAndBackslashesAreEscaped() {
        SimplePdf pdf = new SimplePdf();
        pdf.newPage();
        pdf.text(0, 40f, 700f, false, 10f, BLACK, "a (b) \\ c");

        byte[] bytes = pdf.toBytes();

        assertTrue(PdfTestSupport.raw(bytes).contains("(a \\(b\\) \\\\ c)"));
        assertEquals(List.of("a (b) \\ c"), PdfTestSupport.texts(bytes));
    }

    @Test
    void fitShortensTooLongTextWithDots() {
        float max = 60f;
        String fitted = SimplePdf.fit("Un text mult prea lung pentru o celulă", false, 8f, max);

        assertTrue(fitted.endsWith("..."), fitted);
        assertTrue(SimplePdf.width(fitted, false, 8f) <= max, fitted);
        assertEquals("scurt", SimplePdf.fit("scurt", false, 8f, max));
    }

    @Test
    void shapesAndTheTitleAreWritten() {
        SimplePdf pdf = new SimplePdf();
        pdf.setTitle("Raport ăș");
        pdf.setCreationDate("D:20261229120500");
        pdf.newPage();
        pdf.fillRect(0, 10f, 10f, 50f, 20f, new float[] {1f, 0f, 0f});
        pdf.strokeRect(0, 10f, 10f, 50f, 20f, BLACK, 0.5f);

        String raw = PdfTestSupport.raw(pdf.toBytes());

        assertTrue(raw.contains("1.00 0.00 0.00 rg 10.00 10.00 50.00 20.00 re f"), raw);
        assertTrue(raw.contains("0.50 w 10.00 10.00 50.00 20.00 re S"), raw);
        assertTrue(raw.contains("/Title <FEFF00520061007000"), raw);
        assertTrue(raw.contains("/CreationDate (D:20261229120500)"), raw);
        assertFalse(raw.contains("/ActualText"));
    }
}