package ro.rail.server.report;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import org.junit.jupiter.api.Test;
import ro.rail.common.model.Conflict;
import ro.rail.common.model.DayTime;
import ro.rail.common.model.RouteStop;
import ro.rail.common.model.Train;
import ro.rail.common.model.TrainRun;

class MarkdownReportGeneratorTest {

    private static final LocalDate TODAY = LocalDate.of(2026, 12, 29);
    private static final LocalDate YESTERDAY = TODAY.minusDays(1);
    private static final LocalDateTime NOW = LocalDateTime.of(2026, 12, 29, 12, 5);

    private final MarkdownReportGenerator generator = new MarkdownReportGenerator();

    private static final Train IR = new Train("IR1621", "Intercity", List.of(
            new RouteStop(1, "BRV", null, DayTime.of(8, 0)),
            new RouteStop(2, "PLO", DayTime.of(9, 40), DayTime.of(9, 43)),
            new RouteStop(3, "BUC", DayTime.of(10, 30), null)));

    private static final Train R = new Train("R2002", null, IR.stops());

    /** IR1621 întârziat cu 10 min din PLO, cu un conflict acolo; R2002 la timp; ieri un tren cu 3 min. */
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

    private String week() {
        return generator.render(data(ReportPeriod.WEEK), NOW);
    }

    @Test
    void theReportHasATitleATimestampAndTheMainSections() {
        String md = week();

        assertTrue(md.startsWith("# Raport de punctualitate - ultima săptămână (2026-12-23 – 2026-12-29)\n"), md);
        assertTrue(md.contains("Generat la: 2026-12-29 12:05"), md);
        for (String heading : List.of("## Rezumat", "## Evoluția pe zile", "## Trenuri întârziate",
                "## Conflicte de capacitate", "## Orar planificat vs efectiv - 2026-12-29")) {
            assertTrue(md.contains(heading), heading + "\n" + md);
        }
    }

    @Test
    void theSummaryTableShowsTheThreeIndicators() {
        String md = week();

        assertTrue(md.contains("| Trenuri circulate | 3 |"), md);
        assertTrue(md.contains("| Trenuri punctuale (cel mult 5 min) | 2 (66,7%) |"), md);
        assertTrue(md.contains("| Trenuri întârziate (peste 5 min) | 1 |"), md);
        assertTrue(md.contains("| Întârziere medie | 4,3 min |"), md);
        assertTrue(md.contains("| Întârziere maximă | 10 min |"), md);
        assertTrue(md.contains("| Conflicte de capacitate | ⚠️ 1 |"), md);
    }

    @Test
    void theWeekShowsOneRowPerDay() {
        String md = week();

        assertTrue(md.contains("| 2026-12-28 | 1 | 1 (100,0%) | 3,0 min | 0 |"), md);
        assertTrue(md.contains("| 2026-12-29 | 2 | 1 (50,0%) | 5,0 min | ⚠️ 1 |"), md);
    }

    @Test
    void theDayReportHasNoPerDayTable() {
        String md = generator.render(data(ReportPeriod.DAY), NOW);

        assertTrue(md.startsWith("# Raport de punctualitate - ziua 2026-12-29\n"), md);
        assertFalse(md.contains("## Evoluția pe zile"), md);
    }

    @Test
    void delayedTrainsAreMarkedAccordingToTheirDelay() {
        String md = week();

        assertTrue(md.contains("| 2026-12-29 | IR1621 - Intercity | BRV → BUC | 🔴 **+10 min** | +10 min |"), md);
        assertTrue(md.contains("| 2026-12-28 | T9 | A → B | 🟡 **+3 min** | +3 min |"), md);
    }

    @Test
    void conflictsAreListedAndMarked() {
        String md = week();

        assertTrue(md.contains("| 2026-12-29 | ⚠️ PLO | IR1621 | 09:50 | 09:52 | +2 min |"), md);
    }

    @Test
    void theScheduleShowsPlannedAndActualTimesWithDifferencesInBold() {
        String md = week();

        assertTrue(md.contains("### IR1621 - Intercity (BRV → BUC) 🔴 +10 min"), md);
        assertTrue(md.contains("| 1 | BRV | – | – | 08:00 | 08:00 | 0 |  |"), md);
        assertTrue(md.contains("| 2 | PLO | 09:40 | **09:50** | 09:43 | **09:53** | 🔴 +10 min | ⚠️ conflict de capacitate |"), md);
        assertTrue(md.contains("| 3 | BUC | 10:30 | **10:40** | – | – | 🔴 +10 min |  |"), md);
    }

    @Test
    void anOnTimeTrainIsMarkedAsSuchAndHasNothingInBold() {
        String md = week();
        String onTime = md.substring(md.indexOf("### R2002"));

        assertTrue(onTime.startsWith("### R2002 (BRV → BUC) 🟢 la timp"), onTime);
        assertTrue(onTime.contains("| 2 | PLO | 09:40 | 09:40 | 09:43 | 09:43 | 0 |  |"), onTime);
        assertFalse(onTime.substring(0, onTime.indexOf("---")).contains("**"), onTime);
    }

    @Test
    void theScheduleOnlyCoversTheLastDay() {
        String md = week();

        assertFalse(md.contains("### T9"), md);
    }

    @Test
    void theLegendExplainsTheMarks() {
        String md = week();

        assertTrue(md.contains("Legendă: 🟢 la timp · 🟡 întârziere de 1-5 min · 🔴 întârziere de peste 5 min"), md);
    }

    @Test
    void aPeriodWithoutRunsSaysSoInsteadOfPrintingEmptyTables() {
        ReportSource empty = p -> new ReportInput(p.firstDay(TODAY), TODAY, List.of());
        String md = generator.render(new ReportDataService(empty).build(ReportPeriod.DAY), NOW);

        assertTrue(md.contains("_Nu există circulații în perioada aleasă._"), md);
        assertFalse(md.contains("## Rezumat"), md);
    }

    @Test
    void withoutDelaysOrConflictsTheSectionsSaySoWithAGreenMark() {
        ReportSource calm = p -> new ReportInput(TODAY, TODAY, List.of(
                new DayRecords(TODAY, List.of(ReportFixtures.run("T1", TODAY, 0)), List.of())));
        String md = generator.render(new ReportDataService(calm).build(ReportPeriod.DAY), NOW);

        assertTrue(md.contains("_Niciun tren nu a ajuns cu întârziere la destinație._ 🟢"), md);
        assertTrue(md.contains("_Niciun conflict de capacitate în perioadă._ 🟢"), md);
        assertTrue(md.contains("| Conflicte de capacitate | 0 |"), md);
        assertTrue(md.contains("| Întârziere medie | 0,0 min |"), md);
    }

    @Test
    void aBarInATrainNameDoesNotBreakTheTable() {
        Train odd = new Train("T7", "Rapid | Nord", List.of(
                new RouteStop(1, "A", null, DayTime.of(8, 0)),
                new RouteStop(2, "B", DayTime.of(10, 0), null)));
        TrainRun run = TrainRun.scheduled(odd, TODAY);
        TrainRun late = new TrainRun(odd, TODAY, List.of(run.stops().get(0), run.stops().get(1).withDelay(8)));
        ReportSource source = p -> new ReportInput(TODAY, TODAY,
                List.of(new DayRecords(TODAY, List.of(late), List.of())));

        String md = generator.render(new ReportDataService(source).build(ReportPeriod.DAY), NOW);

        assertTrue(md.contains("T7 - Rapid \\| Nord"), md);
    }

    @Test
    void generateReturnsUtf8BytesOfTheSameText() {
        ReportData data = data(ReportPeriod.WEEK);

        byte[] bytes = generator.generate(data, NOW);

        assertEquals(generator.render(data, NOW), new String(bytes, StandardCharsets.UTF_8));
        assertEquals(ReportFormat.MARKDOWN, generator.format());
    }

    @Test
    void everyTableRowHasTheSameNumberOfColumnsAsItsHeader() {
        String md = week();
        int columns = -1;
        for (String line : md.split("\n")) {
            if (!line.startsWith("|")) {
                columns = -1;
                continue;
            }
            int count = line.replace("\\|", "").length() - line.replace("\\|", "").replace("|", "").length();
            if (columns == -1) {
                columns = count;
            }
            assertEquals(columns, count, line);
        }
    }
}