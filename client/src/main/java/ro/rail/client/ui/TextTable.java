package ro.rail.client.ui;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Tabel în text, cu coloane aliniate: antet, linie de separare și rânduri. Celulele goale ({@code null}) apar ca „-”. */
public final class TextTable {

    private static final String GAP = "  ";

    private final List<String> headers;
    private final List<List<String>> rows = new ArrayList<>();
    private final Set<Integer> rightAligned = new HashSet<>();

    public TextTable(String... headers) {
        if (headers.length == 0) {
            throw new IllegalArgumentException("Tabelul are nevoie de cel puțin o coloană");
        }
        this.headers = List.of(headers);
    }

    /** Aliniază la dreapta coloanele date (de la 0), potrivit pentru numere. */
    public TextTable alignRight(int... columns) {
        for (int c : columns) {
            rightAligned.add(c);
        }
        return this;
    }

    /** @throws IllegalArgumentException dacă numărul de celule nu e cel al antetului */
    public TextTable add(Object... cells) {
        if (cells.length != headers.size()) {
            throw new IllegalArgumentException(
                    "Rândul are " + cells.length + " celule, tabelul are " + headers.size() + " coloane");
        }
        List<String> row = new ArrayList<>(cells.length);
        for (Object cell : cells) {
            row.add(cell == null ? "-" : cell.toString());
        }
        rows.add(row);
        return this;
    }

    public int rowCount() {
        return rows.size();
    }

    public String render() {
        int[] widths = new int[headers.size()];
        for (int i = 0; i < widths.length; i++) {
            widths[i] = headers.get(i).length();
            for (List<String> row : rows) {
                widths[i] = Math.max(widths[i], row.get(i).length());
            }
        }
        StringBuilder sb = new StringBuilder();
        line(sb, headers, widths);
        List<String> separator = new ArrayList<>();
        for (int w : widths) {
            separator.add("-".repeat(w));
        }
        line(sb, separator, widths);
        for (List<String> row : rows) {
            line(sb, row, widths);
        }
        return sb.toString();
    }

    private void line(StringBuilder sb, List<String> cells, int[] widths) {
        StringBuilder line = new StringBuilder();
        for (int i = 0; i < cells.size(); i++) {
            if (i > 0) {
                line.append(GAP);
            }
            String cell = cells.get(i);
            String pad = " ".repeat(widths[i] - cell.length());
            line.append(rightAligned.contains(i) ? pad + cell : cell + pad);
        }
        int end = line.length();
        while (end > 0 && line.charAt(end - 1) == ' ') {
            end--;
        }
        sb.append(line, 0, end).append('\n');
    }
}