package ro.rail.server.report;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Scriitor PDF minimal, fără dependențe: pagini A4 cu text, dreptunghiuri colorate și linii.
 *
 * <p>Textul folosește fonturile standard Helvetica și Helvetica-Bold (neîncorporate, deci prezente în orice
 * cititor de PDF), cu codificarea WinAnsi. WinAnsi nu are ă, ș, ț (nici majusculele lor), iar fonturile de
 * substituție ale cititoarelor nu le au toate, deci aceste litere se scriu ca litera de bază (a, s, t) și semnul
 * (accentul breve, respectiv virgula de dedesubt) se desenează ca formă vectorială. Textul real al fiecărei
 * bucăți cu astfel de litere se păstrează în {@code /ActualText}, pentru selectare, copiere și căutare.
 * Caracterele pe care fontul nu le poate scrie devin „?”.
 *
 * <p>Coordonatele sunt cele din PDF: originea în colțul din stânga jos, y crește în sus, unitatea e punctul.
 */
final class SimplePdf {

    static final float PAGE_WIDTH = 595f;
    static final float PAGE_HEIGHT = 842f;

    private static final int[] HELVETICA = {
            278, 278, 355, 556, 556, 889, 667, 191, 333, 333, 389, 584, 278, 333, 278, 278,
            556, 556, 556, 556, 556, 556, 556, 556, 556, 556, 278, 278, 584, 584, 584, 556,
            1015, 667, 667, 722, 722, 667, 611, 778, 722, 278, 500, 667, 556, 833, 722, 778,
            667, 778, 722, 667, 611, 722, 667, 944, 667, 667, 611, 278, 278, 278, 469, 556,
            333, 556, 556, 500, 556, 556, 278, 556, 556, 222, 222, 500, 222, 833, 556, 556,
            556, 556, 333, 500, 278, 556, 500, 722, 500, 500, 500, 334, 260, 334, 584};

    private static final int[] HELVETICA_BOLD = {
            278, 333, 474, 556, 556, 889, 722, 238, 333, 333, 389, 584, 278, 333, 278, 278,
            556, 556, 556, 556, 556, 556, 556, 556, 556, 556, 333, 333, 584, 584, 584, 611,
            975, 722, 722, 722, 722, 667, 611, 778, 722, 278, 556, 722, 611, 833, 722, 778,
            667, 778, 722, 667, 611, 722, 667, 944, 667, 667, 611, 333, 278, 333, 584, 556,
            333, 556, 611, 556, 611, 556, 333, 611, 611, 278, 278, 556, 278, 889, 611, 611,
            611, 611, 389, 556, 333, 611, 556, 778, 556, 556, 500, 389, 280, 389, 584};

    private final List<StringBuilder> pages = new ArrayList<>();
    private String title = "";
    private String creationDate = "";

    void setTitle(String title) {
        this.title = title;
    }

    /** Data creării, în forma PDF {@code D:AAAALLZZOOMMSS}. */
    void setCreationDate(String pdfDate) {
        this.creationDate = pdfDate;
    }

    /** Adaugă o pagină goală și întoarce numărul ei (de la 0). */
    int newPage() {
        pages.add(new StringBuilder());
        return pages.size() - 1;
    }

    int pageCount() {
        return pages.size();
    }

    /** Text cu baza în (x, y). */
    void text(int page, float x, float y, boolean bold, float size, float[] rgb, String text) {
        if (text.isEmpty()) {
            return;
        }
        StringBuilder c = pages.get(page);
        boolean accented = text.chars().anyMatch(ch -> accentOf((char) ch) != Accent.NONE);
        if (accented) {
            c.append("/Span << /ActualText ").append(hexString(text)).append(" >> BDC\n");
        }
        c.append("BT ").append(color(rgb)).append(" rg /").append(bold ? "F2" : "F1").append(' ')
                .append(n(size)).append(" Tf ").append(n(x)).append(' ').append(n(y)).append(" Td (");
        for (byte b : encode(text)) {
            int v = b & 0xFF;
            if (v == '(' || v == ')' || v == '\\') {
                c.append('\\').append((char) v);
            } else if (v < 32 || v > 126) {
                c.append('\\').append(String.format(Locale.ROOT, "%03o", v));
            } else {
                c.append((char) v);
            }
        }
        c.append(") Tj ET\n");
        if (accented) {
            for (int i = 0; i < text.length(); i++) {
                Accent accent = accentOf(text.charAt(i));
                if (accent != Accent.NONE) {
                    float before = width(text.substring(0, i), bold, size);
                    float glyph = width(text.substring(i, i + 1), bold, size);
                    drawAccent(c, accent, Character.isUpperCase(text.charAt(i)), x + before, glyph, y, size, bold, rgb);
                }
            }
            c.append("EMC\n");
        }
    }

    private enum Accent { NONE, BREVE, COMMA }

    private static Accent accentOf(char c) {
        switch (c) {
            case 'ă': case 'Ă':
                return Accent.BREVE;
            case 'ș': case 'ş': case 'Ș': case 'Ş': case 'ț': case 'ţ': case 'Ț': case 'Ţ':
                return Accent.COMMA;
            default:
                return Accent.NONE;
        }
    }

    /** Litera de bază pentru ă, ș, ț (și majuscule), altfel caracterul însuși. */
    private static char baseOf(char c) {
        switch (c) {
            case 'ă': return 'a';
            case 'Ă': return 'A';
            case 'ș': case 'ş': return 's';
            case 'Ș': case 'Ş': return 'S';
            case 'ț': case 'ţ': return 't';
            case 'Ț': case 'Ţ': return 'T';
            default: return c;
        }
    }

    /** Desenează semnul peste/sub litera care începe la {@code left} și are lățimea {@code glyph}. */
    private static void drawAccent(StringBuilder c, Accent accent, boolean upper, float left, float glyph,
                                   float y, float size, boolean bold, float[] rgb) {
        float cx = left + glyph * 0.5f;
        if (accent == Accent.BREVE) {
            float base = y + size * (upper ? 0.78f : 0.57f);
            float half = size * 0.11f;
            c.append(color(rgb)).append(" RG ").append(n(size * (bold ? 0.09f : 0.07f))).append(" w 1 J ")
                    .append(n(cx - half)).append(' ').append(n(base + size * 0.10f)).append(" m ")
                    .append(n(cx - half * 0.8f)).append(' ').append(n(base - size * 0.02f)).append(' ')
                    .append(n(cx + half * 0.8f)).append(' ').append(n(base - size * 0.02f)).append(' ')
                    .append(n(cx + half)).append(' ').append(n(base + size * 0.10f)).append(" c S\n");
        } else {
            // virgulă: un pătrățel cu coadă oblică, sub linia de bază
            float top = y - size * 0.03f;
            float[] p = {
                    -0.05f, 0f, 0.05f, 0f, 0.05f, -0.07f, 0.01f, -0.19f, -0.02f, -0.17f, 0.015f, -0.08f, -0.05f, -0.07f};
            StringBuilder path = new StringBuilder(color(rgb)).append(" rg ");
            for (int i = 0; i < p.length; i += 2) {
                path.append(n(cx + p[i] * size)).append(' ').append(n(top + p[i + 1] * size))
                        .append(i == 0 ? " m " : " l ");
            }
            c.append(path).append("f\n");
        }
    }

    /** Dreptunghi umplut; (x, y) este colțul din stânga jos. */
    void fillRect(int page, float x, float y, float w, float h, float[] rgb) {
        pages.get(page).append(color(rgb)).append(" rg ")
                .append(n(x)).append(' ').append(n(y)).append(' ').append(n(w)).append(' ').append(n(h))
                .append(" re f\n");
    }

    /** Contur de dreptunghi. */
    void strokeRect(int page, float x, float y, float w, float h, float[] rgb, float lineWidth) {
        pages.get(page).append(color(rgb)).append(" RG ").append(n(lineWidth)).append(" w ")
                .append(n(x)).append(' ').append(n(y)).append(' ').append(n(w)).append(' ').append(n(h))
                .append(" re S\n");
    }

    /** Lățimea textului în puncte, cu metricile Helvetica. */
    static float width(String text, boolean bold, float size) {
        int[] table = bold ? HELVETICA_BOLD : HELVETICA;
        int total = 0;
        for (byte b : encode(text)) {
            int v = b & 0xFF;
            total += v >= 32 && v <= 126 ? table[v - 32] : widthOfOther(v, table);
        }
        return total * size / 1000f;
    }

    /** Textul scurtat cu „...” la sfârșit, ca să nu depășească {@code maxWidth}. */
    static String fit(String text, boolean bold, float size, float maxWidth) {
        if (width(text, bold, size) <= maxWidth) {
            return text;
        }
        String cut = text;
        while (!cut.isEmpty() && width(cut + "...", bold, size) > maxWidth) {
            cut = cut.substring(0, cut.length() - 1);
        }
        return cut + "...";
    }

    /** Textul codificat pentru font: WinAnsi, cu ă, ș, ț puse ca literele de bază (semnul se desenează separat). */
    static byte[] encode(String text) {
        byte[] out = new byte[text.length()];
        for (int i = 0; i < text.length(); i++) {
            out[i] = (byte) codeOf(baseOf(text.charAt(i)));
        }
        return out;
    }

    private static int codeOf(char c) {
        if (c == '–') {
            return 0x96;
        }
        if (c >= 32 && c <= 126 || c >= 0xA0 && c <= 0xFF) {
            return c;
        }
        return '?';
    }

    /** Lățimea unui cod din afara ASCII: o literă cu accent are lățimea literei de bază (î ca i, â ca a). */
    private static int widthOfOther(int code, int[] table) {
        if (code == 0xB7) {
            return 278;
        }
        if (code >= 0xC0) {
            char base = Normalizer.normalize(String.valueOf((char) code), Normalizer.Form.NFD).charAt(0);
            if (base >= 32 && base <= 126 && base != (char) code) {
                // ì, í, î, ï sunt mai late decât i (278, nu 222) în Helvetica
                return base == 'i' ? Math.max(table[base - 32], 278) : table[base - 32];
            }
        }
        return 556;
    }

    /** Documentul complet. */
    byte[] toBytes() {
        if (pages.isEmpty()) {
            newPage();
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        List<Integer> offsets = new ArrayList<>();
        write(out, "%PDF-1.4\n%\u00e2\u00e3\u00cf\u00d3\n");

        int pageCount = pages.size();
        StringBuilder kids = new StringBuilder();
        for (int i = 0; i < pageCount; i++) {
            kids.append(6 + 2 * i).append(" 0 R ");
        }
        object(out, offsets, "<< /Type /Catalog /Pages 2 0 R >>");
        object(out, offsets, "<< /Type /Pages /Kids [" + kids + "] /Count " + pageCount + " >>");
        object(out, offsets, "<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica /Encoding /WinAnsiEncoding >>");
        object(out, offsets, "<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica-Bold /Encoding /WinAnsiEncoding >>");
        object(out, offsets, "<< /Title " + hexString(title) + " /Producer (Simulator trafic feroviar) "
                + (creationDate.isEmpty() ? "" : "/CreationDate (" + creationDate + ") ") + ">>");
        for (int i = 0; i < pageCount; i++) {
            int contents = 7 + 2 * i;
            object(out, offsets, "<< /Type /Page /Parent 2 0 R /MediaBox [0 0 " + (int) PAGE_WIDTH + " "
                    + (int) PAGE_HEIGHT + "] /Resources << /Font << /F1 3 0 R /F2 4 0 R >> >> /Contents "
                    + contents + " 0 R >>");
            byte[] content = pages.get(i).toString().getBytes(StandardCharsets.ISO_8859_1);
            offsets.add(out.size());
            write(out, contents + " 0 obj\n<< /Length " + content.length + " >>\nstream\n");
            out.writeBytes(content);
            write(out, "\nendstream\nendobj\n");
        }

        int xref = out.size();
        write(out, "xref\n0 " + (offsets.size() + 1) + "\n0000000000 65535 f \n");
        for (int offset : offsets) {
            write(out, String.format(Locale.ROOT, "%010d 00000 n \n", offset));
        }
        write(out, "trailer\n<< /Size " + (offsets.size() + 1) + " /Root 1 0 R /Info 5 0 R >>\nstartxref\n"
                + xref + "\n%%EOF\n");
        return out.toByteArray();
    }

    private static void object(ByteArrayOutputStream out, List<Integer> offsets, String body) {
        offsets.add(out.size());
        write(out, (offsets.size()) + " 0 obj\n" + body + "\nendobj\n");
    }

    private static void write(ByteArrayOutputStream out, String text) {
        out.writeBytes(text.getBytes(StandardCharsets.ISO_8859_1));
    }

    /** Șir PDF în UTF-16BE hexazecimal, ca titlul să păstreze diacriticele. */
    private static String hexString(String text) {
        StringBuilder sb = new StringBuilder("<FEFF");
        for (char c : text.toCharArray()) {
            sb.append(String.format(Locale.ROOT, "%04X", (int) c));
        }
        return sb.append('>').toString();
    }

    private static String color(float[] rgb) {
        return n(rgb[0]) + " " + n(rgb[1]) + " " + n(rgb[2]);
    }

    private static String n(float value) {
        return String.format(Locale.ROOT, "%.2f", value);
    }
}