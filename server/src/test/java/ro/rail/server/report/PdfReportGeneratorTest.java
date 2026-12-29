package ro.rail.server.report;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import ro.rail.common.model.Conflict;
import ro.rail.common.model.DayTime;
import ro.rail.common.model.RouteStop;
import ro.rail.common.model.Train;
import ro.rail.common.model.TrainRun;

class PdfReportGeneratorTest {

    private static final LocalDate TODAY = LocalDate.of(2026, 12, 29);
    private static final LocalDate YESTERDAY = TODAY.minusDays(1);
    private static final LocalDateTime NOW = LocalDateTime.of(2026, 12, 29, 12, 5);

    // culorile din generator, așa cum apar în PDF
    private static final String RED = "1.00 0.84 0.84 rg";
    private static final String YELLOW = "1.00 0.95 0.72 rg";
    private static final String ORANGE = "1.00 0.87 0.68 rg";

    private final PdfReportGenerator generator = new PdfReportGenerator();

    private static final Train IR = new Train("IR1621", "Intercity", List.of(
            new RouteStop(1, "BRV", null, DayTime.of(8, 0)),
            new RouteStop(2, "PLO", DayTime.of(9, 40), DayTime.of(9, 43)),
            new RouteStop(3, "BUC", DayTime.of(10, 30), null)));

    private static final Train R = new Train("R2002", null, IR.stops());

    /** Aceleași date ca la raportul Markdown: IR1621 cu 10 min și un conflict, R2002 la timp, ieri 3 min. */
    private static ReportData data(ReportPeriod period) {
        TrainRun scheduled = TrainRun.scheduled(IR, TODAY);
        TrainRun late = new TrainRun(IR, TODAY, List.of(scheduled.stops().get(0),
                scheduled.stops().get(1).withDelay(10), scheduled.stops().get(2).withDelay(10)));
        Conflict conflict = new Conflict("PLO", "IR1621", TODAY, 2, DayTime.of(9, 50), DayTime.of(9, 52));
        ReportSource source = p -> new ReportInput(p.firstDay(TODAY), TODAY, List.of(
                new DayRecords(YESTERDAY, List.of(ReportFixtures.run("T9", YESTERDAY, 3)), List.of()),
                new DayRecords(TODAY, List.of(late, TrainRun.scheduled(R, TODAY)), List.of(conflict))));
        return new ReportDataService(source).build(period);
    }

    private static ReportData calm() {
        ReportSource source = p -> new ReportInput(TODAY, TODAY, List.of(
                new DayRecords(TODAY, List.of(ReportFixtures.run("T1", TODAY, 0)), List.of())));
        return new ReportDataService(source).build(ReportPeriod.DAY);
    }

    private byte[] week() {
        return generator.generate(data(ReportPeriod.WEEK), NOW);
    }

    @Test
    void theResultIsAWellFormedPdfWithTheRightFormat() {
        byte[] pdf = week();

        PdfTestSupport.assertWellFormed(pdf);
        assertEquals(ReportFormat.PDF, generator.format());
        assertTrue(PdfTestSupport.raw(pdf).contains("/Title <FEFF"), "titlul documentului");
    }

    @Test
    void theReportHasATitleATimestampAndTheMainSections() {
        List<String> texts = PdfTestSupport.texts(week());

        assertTrue(texts.contains("Raport de punctualitate - ultima săptămână"), texts.toString());
        assertTrue(texts.contains("Perioada 2026-12-23 – 2026-12-29"), texts.toString());
        assertTrue(texts.contains("Generat la: 2026-12-29 12:05"), texts.toString());
        for (String heading : List.of("Rezumat", "Evoluția pe zile", "Trenuri întârziate",
                "Conflicte de capacitate", "Orar planificat vs efectiv - 2026-12-29", "Legendă")) {
            assertTrue(texts.contains(heading), heading + "\n" + texts);
        }
    }

    @Test
    void theDayReportHasNoPerDayTableAndShowsTheDateInTheTitle() {
        List<String> texts = PdfTestSupport.texts(generator.generate(data(ReportPeriod.DAY), NOW));

        assertTrue(texts.contains("Raport de punctualitate - ziua 2026-12-29"), texts.toString());
        assertFalse(texts.contains("Evoluția pe zile"), texts.toString());
    }

    @Test
    void theSummaryShowsTheThreeIndicators() {
        List<String> texts = PdfTestSupport.texts(week());

        assertTrue(texts.contains("Trenuri circulate"));
        assertTrue(texts.contains("2 (66,7%)"), texts.toString());
        assertTrue(texts.contains("4,3 min"), texts.toString());
        assertTrue(texts.contains("10 min"), texts.toString());
        assertTrue(texts.contains("Conflicte de capacitate"));
    }

    @Test
    void delayedTrainsConflictsAndTheScheduleAreListed() {
        String text = PdfTestSupport.allText(week());

        assertTrue(text.contains("IR1621 - Intercity"), text);
        assertTrue(text.contains("BRV -> BUC"), text);
        assertTrue(text.contains("+10 min"), text);
        assertTrue(text.contains("CONFLICT PLO"), text);
        assertTrue(text.contains("Conflict de capacitate"), text);
        assertTrue(text.contains("IR1621 - Intercity (BRV -> BUC)  "), text);
        assertTrue(text.contains("R2002 (BRV -> BUC)  "), text);
        assertTrue(text.contains("la timp"), text);
    }

    @Test
    void theScheduleShowsPlannedAndActualTimes() {
        List<String> texts = PdfTestSupport.texts(week());

        for (String time : List.of("09:40", "09:50", "09:43", "09:53", "10:30", "10:40", "08:00")) {
            assertTrue(texts.contains(time), time + "\n" + texts);
        }
        assertTrue(texts.contains("Sosire\nplanificată") || texts.contains("planificată"), texts.toString());
        assertTrue(texts.contains("efectivă"), texts.toString());
    }

    @Test
    void delaysAndConflictsAreMarkedWithColours() {
        byte[] withProblems = week();
        byte[] withoutProblems = generator.generate(calm(), NOW);

        // fără probleme, fiecare culoare apare o singură dată: în legendă
        assertEquals(1, PdfTestSupport.count(withoutProblems, RED));
        assertEquals(1, PdfTestSupport.count(withoutProblems, YELLOW));
        assertEquals(1, PdfTestSupport.count(withoutProblems, ORANGE));
        assertTrue(PdfTestSupport.count(withProblems, RED) > 1, "roșu pentru întârzieri de peste 5 min");
        assertTrue(PdfTestSupport.count(withProblems, YELLOW) > 1, "galben pentru întârzieri de 1-5 min");
        assertTrue(PdfTestSupport.count(withProblems, ORANGE) > 1, "portocaliu pentru conflicte");
    }

    @Test
    void withoutDelaysOrConflictsTheSectionsSaySo() {
        List<String> texts = PdfTestSupport.texts(generator.generate(calm(), NOW));

        assertTrue(texts.contains("Niciun tren nu a ajuns cu întârziere la destinație."), texts.toString());
        assertTrue(texts.contains("Niciun conflict de capacitate în perioadă."), texts.toString());
    }

    @Test
    void aPeriodWithoutRunsSaysSoInsteadOfPrintingEmptyTables() {
        ReportSource empty = p -> new ReportInput(p.firstDay(TODAY), TODAY, List.of());

        byte[] pdf = generator.generate(new ReportDataService(empty).build(ReportPeriod.DAY), NOW);
        List<String> texts = PdfTestSupport.texts(pdf);

        PdfTestSupport.assertWellFormed(pdf);
        assertTrue(texts.contains("Nu există circulații în perioada aleasă."), texts.toString());
        assertFalse(texts.contains("Rezumat"), texts.toString());
        assertEquals(1, PdfTestSupport.pageCount(pdf));
    }

    @Test
    void aLongReportContinuesOnNewPagesWithRepeatedHeadersAndPageNumbers() {
        List<TrainRun> runs = new ArrayList<>();
        for (int i = 0; i < 40; i++) {
            runs.add(ReportFixtures.run("R" + (3000 + i), TODAY, i % 4 == 0 ? 7 : 0));
        }
        ReportSource source = p -> new ReportInput(TODAY, TODAY, List.of(new DayRecords(TODAY, runs, List.of())));

        byte[] pdf = generator.generate(new ReportDataService(source).build(ReportPeriod.DAY), NOW);
        List<String> texts = PdfTestSupport.texts(pdf);
        int pages = PdfTestSupport.pageCount(pdf);

        PdfTestSupport.assertWellFormed(pdf);
        assertTrue(pages > 2, "pagini: " + pages);
        for (int page = 1; page <= pages; page++) {
            assertTrue(texts.contains("Pagina " + page + " din " + pages), "pagina " + page);
        }
        // fiecare tren are propriul tabel (cu antet, repetat dacă tabelul trece pe pagina următoare)
        assertTrue(texts.stream().filter(t -> t.equals("Oprire")).count() >= 40);
        assertTrue(texts.contains("R3039 (A -> B)  "), texts.toString());
    }

    @Test
    void specialCharactersInNamesDoNotBreakTheFile() {
        Train odd = new Train("T7", "Rapid (Nord) \\ Sud", List.of(
                new RouteStop(1, "A", null, DayTime.of(8, 0)),
                new RouteStop(2, "B", DayTime.of(10, 0), null)));
        TrainRun run = TrainRun.scheduled(odd, TODAY);
        TrainRun late = new TrainRun(odd, TODAY, List.of(run.stops().get(0), run.stops().get(1).withDelay(8)));
        ReportSource source = p -> new ReportInput(TODAY, TODAY,
                List.of(new DayRecords(TODAY, List.of(late), List.of())));

        byte[] pdf = generator.generate(new ReportDataService(source).build(ReportPeriod.DAY), NOW);

        PdfTestSupport.assertWellFormed(pdf);
        assertTrue(PdfTestSupport.allText(pdf).contains("T7 - Rapid (Nord) \\ Sud"));
    }

    @Test
    void aVeryLongTrainNameIsShortenedToFitItsCell() {
        Train longName = new Train("T8", "N".repeat(200), List.of(
                new RouteStop(1, "A", null, DayTime.of(8, 0)),
                new RouteStop(2, "B", DayTime.of(10, 0), null)));
        TrainRun run = TrainRun.scheduled(longName, TODAY);
        TrainRun late = new TrainRun(longName, TODAY, List.of(run.stops().get(0), run.stops().get(1).withDelay(8)));
        ReportSource source = p -> new ReportInput(TODAY, TODAY,
                List.of(new DayRecords(TODAY, List.of(late), List.of())));

        byte[] pdf = generator.generate(new ReportDataService(source).build(ReportPeriod.DAY), NOW);

        PdfTestSupport.assertWellFormed(pdf);
        assertTrue(PdfTestSupport.texts(pdf).stream().anyMatch(t -> t.startsWith("T8 - NNN") && t.endsWith("...")));
        assertFalse(PdfTestSupport.allText(pdf).contains("N".repeat(150)));
    }

    @Test
    void theSameDataGivesTheSameBytes() {
        assertArrayEquals(week(), week());
    }
}