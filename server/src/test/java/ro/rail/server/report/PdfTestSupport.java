package ro.rail.server.report;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Ajutătoare pentru testele PDF: citește textul din pagini și verifică structura fișierului. */
final class PdfTestSupport {

    private static final Pattern TEXT_OP = Pattern.compile(
            "(?s)(?:/Span << /ActualText <([0-9A-F]+)> >> BDC\\n)?BT [^\\n]*? \\(((?:\\\\.|[^\\\\)])*)\\) Tj ET");

    private PdfTestSupport() {
    }

    static String raw(byte[] pdf) {
        return new String(pdf, StandardCharsets.ISO_8859_1);
    }

    static int count(byte[] pdf, String what) {
        String text = raw(pdf);
        int count = 0;
        for (int i = text.indexOf(what); i >= 0; i = text.indexOf(what, i + what.length())) {
            count++;
        }
        return count;
    }

    /** Textele din PDF, în ordinea scrierii; unde există {@code /ActualText}, textul real cu diacritice. */
    static List<String> texts(byte[] pdf) {
        List<String> out = new ArrayList<>();
        Matcher m = TEXT_OP.matcher(raw(pdf));
        while (m.find()) {
            out.add(m.group(1) != null ? fromHex(m.group(1)) : unescape(m.group(2)));
        }
        return out;
    }

    static String allText(byte[] pdf) {
        return String.join("\n", texts(pdf));
    }

    static int pageCount(byte[] pdf) {
        return count(pdf, "/Type /Page /Parent");
    }

    /** Verifică antetul, sfârșitul și că fiecare intrare din xref arată exact spre obiectul ei. */
    static void assertWellFormed(byte[] pdf) {
        String text = raw(pdf);
        assertTrue(text.startsWith("%PDF-1.4\n"), "antet");
        assertTrue(text.endsWith("%%EOF\n"), "sfârșit");
        Matcher start = Pattern.compile("startxref\\n(\\d+)\\n").matcher(text);
        assertTrue(start.find(), "startxref");
        int xref = Integer.parseInt(start.group(1));
        assertTrue(text.startsWith("xref\n", xref), "xref la offsetul indicat");
        Matcher header = Pattern.compile("xref\\n0 (\\d+)\\n").matcher(text);
        assertTrue(header.find(xref));
        int size = Integer.parseInt(header.group(1));
        assertTrue(text.contains("/Size " + size), "Size din trailer");
        String[] lines = text.substring(header.end(), text.indexOf("trailer", header.end())).split("\n");
        assertEquals(size, lines.length, "intrări în xref");
        for (int i = 1; i < size; i++) {
            int offset = Integer.parseInt(lines[i].substring(0, 10));
            assertTrue(text.startsWith(i + " 0 obj\n", offset), "obiectul " + i + " la offsetul " + offset);
        }
    }

    private static String fromHex(String hex) {
        StringBuilder sb = new StringBuilder();
        for (int i = 4; i + 4 <= hex.length(); i += 4) { // sar peste FEFF
            sb.append((char) Integer.parseInt(hex.substring(i, i + 4), 16));
        }
        return sb.toString();
    }

    private static String unescape(String literal) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < literal.length(); i++) {
            char c = literal.charAt(i);
            if (c != '\\') {
                sb.append(c);
            } else if (Character.isDigit(literal.charAt(i + 1))) {
                int code = Integer.parseInt(literal.substring(i + 1, i + 4), 8);
                sb.append(code == 0x96 ? '–' : (char) code);
                i += 3;
            } else {
                sb.append(literal.charAt(++i));
            }
        }
        return sb.toString();
    }
}