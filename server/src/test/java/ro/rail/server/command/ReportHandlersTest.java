package ro.rail.server.command;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonObject;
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
import ro.rail.common.model.DayTime;
import ro.rail.common.model.Role;
import ro.rail.common.model.RouteStop;
import ro.rail.common.model.Train;
import ro.rail.common.model.TrainRun;
import ro.rail.common.model.User;
import ro.rail.common.protocol.ErrorCode;
import ro.rail.common.protocol.Operation;
import ro.rail.common.protocol.Request;
import ro.rail.common.protocol.Response;
import ro.rail.server.auth.AuthService;
import ro.rail.server.auth.AuthorizationService;
import ro.rail.server.auth.InMemoryUserDao;
import ro.rail.server.auth.PasswordHasher;
import ro.rail.server.auth.SessionManager;
import ro.rail.server.net.ClientConnection;
import ro.rail.server.report.DayRecords;
import ro.rail.server.report.MarkdownReportGenerator;
import ro.rail.server.report.PdfReportGenerator;
import ro.rail.server.report.ReportDataService;
import ro.rail.server.report.ReportInput;
import ro.rail.server.report.ReportService;
import ro.rail.server.report.ReportSource;

/** GENERATE_REPORT prin dispecer: permisiuni, parametri, fișierul scris, erori. */
class ReportHandlersTest {

    private static final LocalDate TODAY = LocalDate.of(2026, 12, 29);
    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-12-29T11:05:12Z"), ZoneId.of("Europe/Bucharest"));

    private Path root;
    private Path reports;
    private CommandDispatcher dispatcher;
    private ClientConnection connection;
    private String adminToken;
    private String operatorToken;
    private String viewerToken;

    @BeforeEach
    void setUp() throws IOException {
        root = Files.createTempDirectory("rapoarte-handler");
        reports = root.resolve("reports");
        Train train = new Train("IR1621", "Intercity", List.of(
                new RouteStop(1, "BRV", null, DayTime.of(8, 0)),
                new RouteStop(2, "BUC", DayTime.of(10, 30), null)));
        TrainRun scheduled = TrainRun.scheduled(train, TODAY);
        TrainRun late = new TrainRun(train, TODAY, List.of(scheduled.stops().get(0),
                scheduled.stops().get(1).withDelay(9)));
        ReportSource source = period -> new ReportInput(period.firstDay(TODAY), TODAY,
                List.of(new DayRecords(TODAY, List.of(late), List.of())));
        ReportService service = new ReportService(new ReportDataService(source),
                List.of(new MarkdownReportGenerator(), new PdfReportGenerator()), reports, CLOCK);

        InMemoryUserDao users = new InMemoryUserDao();
        SessionManager sessions = new SessionManager();
        AuthService auth = new AuthService(InMemoryUserDao.transactor(), users, new PasswordHasher(1000), sessions);
        users.insert(User.newUser("admin1", auth.hashPassword("Admin#123"), Role.ADMIN));
        users.insert(User.newUser("operator1", auth.hashPassword("Operator#1"), Role.OPERATOR));
        users.insert(User.newUser("vizitator", auth.hashPassword("Viewer#1"), Role.VIEWER));
        AuthorizationService authz = new AuthorizationService();
        dispatcher = new CommandDispatcher(sessions, authz);
        AuthHandlers.register(dispatcher, auth, authz);
        ReportHandlers.register(dispatcher, service);
        connection = new ClientConnection(1, "127.0.0.1:1");
        adminToken = login("admin1", "Admin#123");
        operatorToken = login("operator1", "Operator#1");
        viewerToken = login("vizitator", "Viewer#1");
    }

    @AfterEach
    void tearDown() throws IOException {
        try (Stream<Path> files = Files.walk(root)) {
            files.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
        }
    }

    private String login(String user, String password) {
        JsonObject p = new JsonObject();
        p.addProperty("username", user);
        p.addProperty("password", password);
        return dispatcher.process(new Request(1, Operation.LOGIN, null, p), new ClientConnection(9, "x"))
                .data().get("token").getAsString();
    }

    private Response generate(String token, String period, String format) {
        JsonObject p = new JsonObject();
        if (period != null) {
            p.addProperty("period", period);
        }
        if (format != null) {
            p.addProperty("format", format);
        }
        return dispatcher.process(new Request(5, Operation.GENERATE_REPORT, token, p), connection);
    }

    @Test
    void aPdfReportIsWrittenAndItsLocationIsReturned() throws IOException {
        Response r = generate(adminToken, "DAY", "PDF");

        assertTrue(r.isOk(), String.valueOf(r.message()));
        JsonObject d = r.data();
        Path file = Path.of(d.get("path").getAsString());
        assertEquals(reports.resolve("raport-zi-2026-12-29-130512.pdf").toAbsolutePath(), file);
        assertTrue(Files.isRegularFile(file));
        assertEquals("raport-zi-2026-12-29-130512.pdf", d.get("file").getAsString());
        assertEquals("PDF", d.get("format").getAsString());
        assertEquals("DAY", d.get("period").getAsString());
        assertEquals("2026-12-29", d.get("from").getAsString());
        assertEquals("2026-12-29", d.get("to").getAsString());
        assertEquals(Files.size(file), d.get("bytes").getAsLong());
        assertEquals("%PDF-1.4", new String(Files.readAllBytes(file), 0, 8, StandardCharsets.ISO_8859_1));
    }

    @Test
    void aMarkdownReportForTheWeekContainsTheData() throws IOException {
        Response r = generate(adminToken, "WEEK", "MARKDOWN");

        assertTrue(r.isOk(), String.valueOf(r.message()));
        assertEquals("2026-12-23", r.data().get("from").getAsString());
        String text = Files.readString(Path.of(r.data().get("path").getAsString()), StandardCharsets.UTF_8);
        assertTrue(text.contains("IR1621 - Intercity"), text);
        assertTrue(text.contains("+9 min"), text);
    }

    @Test
    void anyRoleWithTheReportsPermissionMayGenerate() {
        assertTrue(generate(operatorToken, "DAY", "MARKDOWN").isOk());
        assertTrue(generate(viewerToken, "DAY", "MD").isOk());
        assertTrue(generate(adminToken, "day", "pdf").isOk());
    }

    @Test
    void withoutALoginNothingIsGenerated() {
        Response r = generate(null, "DAY", "PDF");

        assertEquals(ErrorCode.AUTH_REQUIRED, r.code());
        assertFalse(Files.exists(reports));
    }

    @Test
    void aMissingOrUnknownPeriodOrFormatIsRefusedWithAClearMessage() {
        Response noPeriod = generate(adminToken, null, "PDF");
        Response badPeriod = generate(adminToken, "MONTH", "PDF");
        Response noFormat = generate(adminToken, "DAY", null);
        Response badFormat = generate(adminToken, "DAY", "DOCX");

        assertEquals(ErrorCode.VALIDATION, noPeriod.code());
        assertEquals("Perioada raportului lipsește (DAY sau WEEK)", noPeriod.message());
        assertEquals(ErrorCode.VALIDATION, badPeriod.code());
        assertTrue(badPeriod.message().contains("MONTH"), badPeriod.message());
        assertEquals(ErrorCode.VALIDATION, noFormat.code());
        assertEquals(ErrorCode.VALIDATION, badFormat.code());
        assertTrue(badFormat.message().contains("DOCX"), badFormat.message());
        assertFalse(Files.exists(reports), "o cerere greșită nu scrie nimic");
    }

    @Test
    void ifTheFileCannotBeWrittenTheClientGetsAnErrorWithTheReason() throws IOException {
        Files.writeString(reports, "fișier în locul directorului");

        Response r = generate(adminToken, "DAY", "PDF");

        assertEquals(ErrorCode.INTERNAL_ERROR, r.code());
        assertTrue(r.message().startsWith("Nu s-a putut scrie raportul"), r.message());
    }

    @Test
    void generatingTwiceKeepsBothReports() throws IOException {
        Response first = generate(adminToken, "DAY", "PDF");
        Response second = generate(adminToken, "DAY", "PDF");

        assertEquals("raport-zi-2026-12-29-130512.pdf", first.data().get("file").getAsString());
        assertEquals("raport-zi-2026-12-29-130512-2.pdf", second.data().get("file").getAsString());
        try (Stream<Path> files = Files.list(reports)) {
            assertEquals(2, files.count());
        }
    }
}