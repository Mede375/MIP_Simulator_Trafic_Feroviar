package ro.rail.server.report;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;
import ro.rail.common.model.Conflict;
import ro.rail.common.model.DayTime;
import ro.rail.common.model.RunStop;
import ro.rail.common.model.TrainRun;

/**
 * Scrie raportul în PDF (A4, pagini multiple), cu aceleași secțiuni ca varianta Markdown: rezumat, evoluția pe
 * zile (la raportul pe săptămână), trenurile întârziate, conflictele și orarul planificat față de cel efectiv.
 *
 * <p>Marcaje prin culoare și text: roșu pentru întârzieri de peste {@value PunctualityStats#PUNCTUAL_LIMIT_MINUTES}
 * minute, galben pentru 1-5 minute, verde pentru „la timp”, portocaliu pentru conflicte de capacitate. Orele
 * efective diferite de plan sunt scrise îngroșat. Tabelele continuă pe pagina următoare cu antetul repetat, iar
 * fiecare pagină are numărul ei în subsol. Documentul nu are nicio dependență externă (vezi {@link SimplePdf}).
 */
public final class PdfReportGenerator implements ReportGenerator {

    private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");
    private static final DateTimeFormatter PDF_DATE = DateTimeFormatter.ofPattern("yyyyMMddHHmmss");
    private static final Locale RO = Locale.forLanguageTag("ro-RO");

    private static final float MARGIN = 40f;
    private static final float TOP = SimplePdf.PAGE_HEIGHT - 45f;
    private static final float BOTTOM = 50f;
    private static final float CONTENT_WIDTH = SimplePdf.PAGE_WIDTH - 2 * MARGIN;
    private static final float FONT = 8f;
    private static final float ROW_HEIGHT = 14f;

    private static final float[] BLACK = {0f, 0f, 0f};
    private static final float[] GRAY = {0.4f, 0.4f, 0.4f};
    private static final float[] BORDER = {0.65f, 0.65f, 0.65f};
    private static final float[] HEADER_FILL = {0.88f, 0.91f, 0.95f};
    private static final float[] RED_FILL = {1f, 0.84f, 0.84f};
    private static final float[] RED_TEXT = {0.65f, 0.08f, 0.08f};
    private static final float[] YELLOW_FILL = {1f, 0.95f, 0.72f};
    private static final float[] YELLOW_TEXT = {0.45f, 0.32f, 0f};
    private static final float[] GREEN_FILL = {0.86f, 0.96f, 0.86f};
    private static final float[] GREEN_TEXT = {0.07f, 0.45f, 0.17f};
    private static final float[] ORANGE_FILL = {1f, 0.87f, 0.68f};
    private static final float[] ORANGE_TEXT = {0.7f, 0.32f, 0f};

    @Override
    public ReportFormat format() {
        return ReportFormat.PDF;
    }

    @Override
    public byte[] generate(ReportData data, LocalDateTime generatedAt) {
        Objects.requireNonNull(data, "data");
        Objects.requireNonNull(generatedAt, "generatedAt");
        SimplePdf pdf = new SimplePdf();
        String title = title(data);
        pdf.setTitle(title);
        pdf.setCreationDate("D:" + generatedAt.format(PDF_DATE));

        Flow flow = new Flow(pdf);
        flow.text(data.period() == ReportPeriod.DAY ? title : "Raport de punctualitate - ultima săptămână",
                true, 16f, BLACK, 22f);
        if (data.period() == ReportPeriod.WEEK) {
            flow.text("Perioada " + data.from() + " – " + data.to(), false, 11f, BLACK, 16f);
        }
        flow.text("Generat la: " + generatedAt.format(STAMP), false, 9f, GRAY, 16f);
        if (data.stats().trains() == 0) {
            flow.text("Nu există circulații în perioada aleasă.", false, 10f, BLACK, 14f);
        } else {
            summary(flow, data.stats());
            if (data.period() == ReportPeriod.WEEK) {
                perDay(flow, data.days());
            }
            delayedTrains(flow, data.delayedTrains());
            conflicts(flow, data.conflicts());
            schedule(flow, data);
            legend(flow);
        }
        footers(pdf, generatedAt);
        return pdf.toBytes();
    }

    private static String title(ReportData data) {
        return data.period() == ReportPeriod.DAY
                ? "Raport de punctualitate - ziua " + data.to()
                : "Raport de punctualitate - ultima săptămână (" + data.from() + " – " + data.to() + ")";
    }

    // ---- secțiuni ----------------------------------------------------------------------------------

    private static void summary(Flow flow, PunctualityStats s) {
        flow.heading("Rezumat");
        List<Col> cols = List.of(new Col("Indicator", 330f, false), new Col("Valoare", CONTENT_WIDTH - 330f, true));
        List<List<Cell>> rows = new ArrayList<>();
        rows.add(List.of(Cell.of("Trenuri circulate"), Cell.bold(String.valueOf(s.trains()))));
        rows.add(List.of(Cell.of("Trenuri punctuale (cel mult " + PunctualityStats.PUNCTUAL_LIMIT_MINUTES + " min)"),
                Cell.bold(s.punctualTrains() + " (" + percent(s) + ")")));
        rows.add(List.of(Cell.of("Trenuri întârziate (peste " + PunctualityStats.PUNCTUAL_LIMIT_MINUTES + " min)"),
                s.lateTrains() > 0
                        ? Cell.colored(String.valueOf(s.lateTrains()), RED_FILL, RED_TEXT)
                        : Cell.bold(String.valueOf(s.lateTrains()))));
        rows.add(List.of(Cell.of("Întârziere medie"), Cell.bold(minutes(s.averageDelay()))));
        rows.add(List.of(Cell.of("Întârziere maximă"), Cell.bold(s.maxDelay() + " min")));
        rows.add(List.of(Cell.of("Conflicte de capacitate"),
                s.conflicts() > 0
                        ? Cell.colored(String.valueOf(s.conflicts()), ORANGE_FILL, ORANGE_TEXT)
                        : Cell.bold("0")));
        flow.table(cols, rows);
    }

    private static void perDay(Flow flow, List<DayStats> days) {
        flow.heading("Evoluția pe zile");
        List<Col> cols = List.of(new Col("Data", 100f, false), new Col("Trenuri", 70f, true),
                new Col("Punctuale", 110f, true), new Col("Întârziere medie", 120f, true),
                new Col("Conflicte", CONTENT_WIDTH - 400f, true));
        List<List<Cell>> rows = new ArrayList<>();
        for (DayStats d : days) {
            PunctualityStats s = d.stats();
            rows.add(List.of(Cell.of(d.date().toString()), Cell.of(String.valueOf(s.trains())),
                    Cell.of(s.punctualTrains() + " (" + percent(s) + ")"), Cell.of(minutes(s.averageDelay())),
                    s.conflicts() > 0
                            ? Cell.colored(String.valueOf(s.conflicts()), ORANGE_FILL, ORANGE_TEXT)
                            : Cell.of("0")));
        }
        flow.table(cols, rows);
    }

    private static void delayedTrains(Flow flow, List<TrainDelay> delayed) {
        flow.heading("Trenuri întârziate");
        if (delayed.isEmpty()) {
            flow.text("Niciun tren nu a ajuns cu întârziere la destinație.", false, 9f, GREEN_TEXT, 14f);
            return;
        }
        List<Col> cols = List.of(new Col("Data", 70f, false), new Col("Tren", 150f, false),
                new Col("Traseu", 95f, false), new Col("Întârziere la destinație", 120f, true),
                new Col("Întârziere maximă", CONTENT_WIDTH - 435f, true));
        List<List<Cell>> rows = new ArrayList<>();
        for (TrainDelay t : delayed) {
            rows.add(List.of(Cell.of(t.date().toString()), Cell.of(trainLabel(t.trainId(), t.trainName())),
                    Cell.of(t.from() + " -> " + t.to()), delayCell(t.delay(), true),
                    Cell.of("+" + t.maxDelay() + " min")));
        }
        flow.table(cols, rows);
    }

    private static void conflicts(Flow flow, List<Conflict> conflicts) {
        flow.heading("Conflicte de capacitate");
        if (conflicts.isEmpty()) {
            flow.text("Niciun conflict de capacitate în perioadă.", false, 9f, GREEN_TEXT, 14f);
            return;
        }
        List<Col> cols = List.of(new Col("Data", 75f, false), new Col("Gara", 90f, false),
                new Col("Tren", 100f, false), new Col("Ora dorită", 70f, true), new Col("Ora acordată", 80f, true),
                new Col("Întârziere suplimentară", CONTENT_WIDTH - 415f, true));
        List<List<Cell>> rows = new ArrayList<>();
        for (Conflict c : conflicts) {
            rows.add(List.of(Cell.of(c.date().toString()),
                    Cell.colored("CONFLICT " + c.stationId(), ORANGE_FILL, ORANGE_TEXT), Cell.of(c.trainId()),
                    Cell.of(c.desiredTime().format()), Cell.of(c.grantedTime().format()),
                    Cell.of("+" + c.extraDelayMinutes() + " min")));
        }
        flow.table(cols, rows);
    }

    private static void schedule(Flow flow, ReportData data) {
        flow.heading("Orar planificat vs efectiv - " + data.to());
        if (data.lastDayRuns().isEmpty()) {
            flow.text("Ziua nu are circulații.", false, 9f, BLACK, 14f);
            return;
        }
        List<Col> cols = List.of(new Col("Oprire", 36f, true), new Col("Gara", 44f, false),
                new Col("Sosire\nplanificată", 66f, true), new Col("Sosire\nefectivă", 62f, true),
                new Col("Plecare\nplanificată", 66f, true), new Col("Plecare\nefectivă", 62f, true),
                new Col("Întârziere", 60f, true), new Col("Observații", CONTENT_WIDTH - 396f, false));
        for (TrainRun run : data.lastDayRuns()) {
            int delay = PunctualityStats.destinationDelay(run);
            Set<Integer> conflictSeqs = data.conflicts().stream()
                    .filter(c -> c.date().equals(run.date()) && c.trainId().equals(run.train().id()))
                    .map(Conflict::seq)
                    .collect(Collectors.toSet());
            float[] labelColor = delay > PunctualityStats.PUNCTUAL_LIMIT_MINUTES ? RED_TEXT
                    : delay > 0 ? YELLOW_TEXT : GREEN_TEXT;
            String label = delay > 0 ? "+" + delay + " min" : "la timp";
            String heading = trainLabel(run.train().id(), run.train().name()) + " ("
                    + run.stops().get(0).stationId() + " -> "
                    + run.stops().get(run.stops().size() - 1).stationId() + ")  ";

            List<List<Cell>> rows = new ArrayList<>();
            for (RunStop s : run.stops()) {
                int d = s.delayMinutes();
                rows.add(List.of(Cell.of(String.valueOf(s.seq())), Cell.of(s.stationId()),
                        Cell.of(time(s.plannedArrival())), actual(s.plannedArrival(), s.actualArrival()),
                        Cell.of(time(s.plannedDeparture())), actual(s.plannedDeparture(), s.actualDeparture()),
                        d > 0 ? delayCell(d, false) : Cell.of("0"),
                        conflictSeqs.contains(s.seq())
                                ? Cell.colored("Conflict de capacitate", ORANGE_FILL, ORANGE_TEXT)
                                : Cell.of("")));
            }
            flow.trainHeading(heading, label, labelColor, 2 * ROW_HEIGHT + 20f);
            flow.table(cols, rows);
        }
    }

    private static void legend(Flow flow) {
        flow.heading("Legendă");
        flow.legendItem(GREEN_FILL, GREEN_TEXT, "la timp");
        flow.legendItem(YELLOW_FILL, YELLOW_TEXT, "întârziere de 1-" + PunctualityStats.PUNCTUAL_LIMIT_MINUTES + " min");
        flow.legendItem(RED_FILL, RED_TEXT, "întârziere de peste " + PunctualityStats.PUNCTUAL_LIMIT_MINUTES + " min");
        flow.legendItem(ORANGE_FILL, ORANGE_TEXT, "conflict de capacitate");
        flow.text("Orele efective diferite de plan sunt scrise îngroșat.", false, 8f, GRAY, 12f);
    }

    private static void footers(SimplePdf pdf, LocalDateTime generatedAt) {
        int total = pdf.pageCount();
        for (int page = 0; page < total; page++) {
            pdf.text(page, MARGIN, 30f, false, 8f, GRAY, "Simulator trafic feroviar - " + generatedAt.format(STAMP));
            String number = "Pagina " + (page + 1) + " din " + total;
            pdf.text(page, SimplePdf.PAGE_WIDTH - MARGIN - SimplePdf.width(number, false, 8f), 30f, false, 8f, GRAY,
                    number);
        }
    }

    // ---- celule și marcaje -------------------------------------------------------------------------

    private static Cell delayCell(int delay, boolean bold) {
        boolean big = delay > PunctualityStats.PUNCTUAL_LIMIT_MINUTES;
        return new Cell("+" + delay + " min", big ? RED_FILL : YELLOW_FILL, big ? RED_TEXT : YELLOW_TEXT, bold);
    }

    private static Cell actual(DayTime planned, DayTime actual) {
        if (actual == null) {
            return Cell.of("–");
        }
        return actual.equals(planned) ? Cell.of(actual.format()) : Cell.bold(actual.format());
    }

    private static String time(DayTime time) {
        return time == null ? "–" : time.format();
    }

    private static String trainLabel(String id, String name) {
        return name == null || name.isBlank() ? id : id + " - " + name;
    }

    private static String percent(PunctualityStats s) {
        return String.format(RO, "%.1f%%", s.punctualPercent());
    }

    private static String minutes(double value) {
        return String.format(RO, "%.1f min", value);
    }

    /** Coloană de tabel: antet (cu „\n” pentru două rânduri), lățime și aliniere. */
    private record Col(String header, float width, boolean right) {
    }

    /** Celulă de tabel: text, culoare de fundal (sau null), culoare de text și îngroșare. */
    private record Cell(String text, float[] fill, float[] color, boolean bold) {

        static Cell of(String text) {
            return new Cell(text, null, BLACK, false);
        }

        static Cell bold(String text) {
            return new Cell(text, null, BLACK, true);
        }

        static Cell colored(String text, float[] fill, float[] color) {
            return new Cell(text, fill, color, true);
        }
    }

    /** Cursorul de scriere: ține pagina și poziția curentă și trece singur pe pagina următoare. */
    private static final class Flow {
        private final SimplePdf pdf;
        private int page;
        private float y;

        Flow(SimplePdf pdf) {
            this.pdf = pdf;
            this.page = pdf.newPage();
            this.y = TOP;
        }

        private void ensure(float height) {
            if (y - height < BOTTOM) {
                page = pdf.newPage();
                y = TOP;
            }
        }

        /** O linie de text; {@code advance} este cât coboară cursorul. */
        void text(String text, boolean bold, float size, float[] color, float advance) {
            ensure(advance);
            y -= advance - 3f;
            pdf.text(page, MARGIN, y, bold, size, color, SimplePdf.fit(text, bold, size, CONTENT_WIDTH));
            y -= 3f;
        }

        void heading(String text) {
            y -= 8f;
            ensure(40f); // titlul nu rămâne singur la sfârșitul paginii
            y -= 14f;
            pdf.text(page, MARGIN, y, true, 12f, BLACK, SimplePdf.fit(text, true, 12f, CONTENT_WIDTH));
            y -= 6f;
        }

        void trainHeading(String text, String label, float[] labelColor, float keepWith) {
            y -= 6f;
            ensure(keepWith);
            y -= 11f;
            String fitted = SimplePdf.fit(text, true, 10f, CONTENT_WIDTH - 70f);
            pdf.text(page, MARGIN, y, true, 10f, BLACK, fitted);
            pdf.text(page, MARGIN + SimplePdf.width(fitted, true, 10f), y, true, 10f, labelColor, label);
            y -= 5f;
        }

        void legendItem(float[] fill, float[] textColor, String label) {
            ensure(16f);
            y -= 13f;
            pdf.fillRect(page, MARGIN, y - 2f, 18f, 10f, fill);
            pdf.strokeRect(page, MARGIN, y - 2f, 18f, 10f, textColor, 0.5f);
            pdf.text(page, MARGIN + 26f, y, false, 9f, BLACK, label);
        }

        void table(List<Col> cols, List<List<Cell>> rows) {
            float headerHeight = headerHeight(cols);
            ensure(headerHeight + ROW_HEIGHT);
            header(cols, headerHeight);
            for (List<Cell> row : rows) {
                if (y - ROW_HEIGHT < BOTTOM) {
                    page = pdf.newPage();
                    y = TOP;
                    header(cols, headerHeight);
                }
                row(cols, row);
            }
            y -= 4f;
        }

        private static float headerHeight(List<Col> cols) {
            int lines = 1;
            for (Col c : cols) {
                lines = Math.max(lines, c.header().split("\n").length);
            }
            return lines * 9.5f + 6f;
        }

        private void header(List<Col> cols, float height) {
            float x = MARGIN;
            for (Col c : cols) {
                pdf.fillRect(page, x, y - height, c.width(), height, HEADER_FILL);
                pdf.strokeRect(page, x, y - height, c.width(), height, BORDER, 0.5f);
                String[] lines = c.header().split("\n");
                for (int i = 0; i < lines.length; i++) {
                    drawText(c, x, y - 9f - i * 9.5f, lines[i], true, BLACK);
                }
                x += c.width();
            }
            y -= height;
        }

        private void row(List<Col> cols, List<Cell> cells) {
            float x = MARGIN;
            for (int i = 0; i < cols.size(); i++) {
                Col c = cols.get(i);
                Cell cell = cells.get(i);
                if (cell.fill() != null) {
                    pdf.fillRect(page, x, y - ROW_HEIGHT, c.width(), ROW_HEIGHT, cell.fill());
                }
                pdf.strokeRect(page, x, y - ROW_HEIGHT, c.width(), ROW_HEIGHT, BORDER, 0.5f);
                drawText(c, x, y - 10f, cell.text(), cell.bold(), cell.color());
                x += c.width();
            }
            y -= ROW_HEIGHT;
        }

        private void drawText(Col col, float x, float baseline, String text, boolean bold, float[] color) {
            String fitted = SimplePdf.fit(text, bold, FONT, col.width() - 8f);
            float textX = col.right()
                    ? x + col.width() - 4f - SimplePdf.width(fitted, bold, FONT)
                    : x + 4f;
            pdf.text(page, textX, baseline, bold, FONT, color, fitted);
        }
    }
}