package ro.rail.server.report;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Scrierea rapoartelor pe disc: nume, conținut, suprascriere, erori. Fără bază de date. */
class ReportServiceTest {

    private static final LocalDate TODAY = LocalDate.of(2026, 12, 29);
    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-12-29T11:05:12Z"), ZoneId.of("Europe/Bucharest"));

    private Path root;
    private Path reports;

    private ReportSource source = period -> new ReportInput(period.firstDay(TODAY), TODAY, List.of(
            new DayRecords(TODAY, List.of(ReportFixtures.run("T1", TODAY, 0), ReportFixtures.run("T2", TODAY, 12)),
                    List.of(ReportFixtures.conflict("T2", TODAY)))));

    @BeforeEach
    void setUp() throws IOException {
        root = Files.createTempDirectory("rapoarte-test");
        reports = root.resolve("reports");
    }

    @AfterEach
    void tearDown() throws IOException {
        try (Stream<Path> files = Files.walk(root)) {
            files.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
        }
    }

    private ReportService service() {
        return new ReportService(new ReportDataService(source),
                List.of(new MarkdownReportGenerator(), new PdfReportGenerator()), reports, CLOCK);
    }

    private List<String> filesIn(Path dir) throws IOException {
        try (Stream<Path> s = Files.list(dir)) {
            return s.map(p -> p.getFileName().toString()).sorted().toList();
        }
    }

    @Test
    void aMarkdownReportIsWrittenWithTheExpectedNameAndContent() throws IOException {
        ReportService.GeneratedReport report = service().generate(ReportPeriod.DAY, ReportFormat.MARKDOWN);

        assertEquals(reports.resolve("raport-zi-2026-12-29-130512.md"), report.file());
        String text = Files.readString(report.file(), StandardCharsets.UTF_8);
        assertTrue(text.startsWith("# Raport de punctualitate - ziua 2026-12-29"), text);
        assertTrue(text.contains("Generat la: 2026-12-29 13:05"), text);
        assertTrue(text.contains("T2"), text);
        assertEquals(Files.size(report.file()), report.bytes());
        assertEquals(ReportFormat.MARKDOWN, report.format());
        assertEquals(ReportPeriod.DAY, report.period());
        assertEquals(TODAY, report.to());
    }

    @Test
    void aPdfReportForTheWeekIsWrittenAsAPdf() throws IOException {
        ReportService.GeneratedReport report = service().generate(ReportPeriod.WEEK, ReportFormat.PDF);

        assertEquals(reports.resolve("raport-saptamana-2026-12-29-130512.pdf"), report.file());
        byte[] bytes = Files.readAllBytes(report.file());
        assertTrue(new String(bytes, 0, 8, StandardCharsets.ISO_8859_1).startsWith("%PDF-1.4"));
        PdfTestSupport.assertWellFormed(bytes);
        assertEquals(LocalDate.of(2026, 12, 23), report.from());
    }

    @Test
    void theReportsDirectoryIsCreatedIfMissing() throws IOException {
        reports = root.resolve("a").resolve("b").resolve("reports");

        service().generate(ReportPeriod.DAY, ReportFormat.MARKDOWN);

        assertTrue(Files.isDirectory(reports));
    }

    @Test
    void anExistingReportIsNeverOverwritten() throws IOException {
        ReportService service = service();
        ReportService.GeneratedReport first = service.generate(ReportPeriod.DAY, ReportFormat.MARKDOWN);
        String firstContent = Files.readString(first.file());

        ReportService.GeneratedReport second = service.generate(ReportPeriod.DAY, ReportFormat.MARKDOWN);
        ReportService.GeneratedReport third = service.generate(ReportPeriod.DAY, ReportFormat.MARKDOWN);

        assertEquals(reports.resolve("raport-zi-2026-12-29-130512-2.md"), second.file());
        assertEquals(reports.resolve("raport-zi-2026-12-29-130512-3.md"), third.file());
        assertEquals(firstContent, Files.readString(first.file()));
        assertEquals(3, filesIn(reports).size());
    }

    @Test
    void noTemporaryFileIsLeftBehind() throws IOException {
        service().generate(ReportPeriod.DAY, ReportFormat.PDF);
        service().generate(ReportPeriod.WEEK, ReportFormat.MARKDOWN);

        assertTrue(filesIn(reports).stream().noneMatch(n -> n.endsWith(".tmp") || n.startsWith(".")),
                filesIn(reports).toString());
        assertEquals(2, filesIn(reports).size());
    }

    @Test
    void ifTheDirectoryCannotBeUsedTheErrorIsClearAndNothingIsWritten() throws IOException {
        Files.writeString(reports, "sunt un fișier, nu un director");

        ReportException e = assertThrows(ReportException.class,
                () -> service().generate(ReportPeriod.DAY, ReportFormat.MARKDOWN));

        assertTrue(e.getMessage().startsWith("Nu s-a putut scrie raportul în "), e.getMessage());
        assertTrue(Files.isRegularFile(reports));
        assertEquals("sunt un fișier, nu un director", Files.readString(reports));
    }

    @Test
    void ifTheDataCannotBeReadNothingIsCreated() {
        source = period -> {
            throw new IllegalStateException("Baza de date nu are o zi curentă");
        };

        assertThrows(IllegalStateException.class, () -> service().generate(ReportPeriod.DAY, ReportFormat.PDF));

        assertFalse(Files.exists(reports));
    }

    @Test
    void aFormatWithoutAGeneratorIsRefused() {
        ReportService onlyMarkdown = new ReportService(new ReportDataService(source),
                List.of(new MarkdownReportGenerator()), reports, CLOCK);

        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> onlyMarkdown.generate(ReportPeriod.DAY, ReportFormat.PDF));

        assertEquals("Formatul PDF nu este disponibil", e.getMessage());
        assertFalse(Files.exists(reports));
    }

    @Test
    void theDirectoryIsExposed() {
        assertEquals(reports, service().directory());
    }
}