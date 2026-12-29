package ro.rail.server;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.util.List;
import java.util.logging.Logger;
import ro.rail.common.model.Role;
import ro.rail.common.model.User;
import ro.rail.common.protocol.Operation;
import ro.rail.server.auth.AdminBootstrap;
import ro.rail.server.auth.AuthService;
import ro.rail.server.auth.AuthorizationService;
import ro.rail.server.auth.PasswordHasher;
import ro.rail.server.auth.SessionManager;
import ro.rail.server.auth.UserService;
import ro.rail.server.command.CommandDispatcher;
import ro.rail.server.dao.JdbcAppMetaDao;
import ro.rail.server.dao.JdbcStationDao;
import ro.rail.server.dao.JdbcTrainDao;
import ro.rail.server.dao.JdbcTrainRunDao;
import ro.rail.server.dao.JdbcUserDao;
import ro.rail.server.db.Database;
import ro.rail.server.db.SchemaInitializer;
import ro.rail.server.importer.DataValidator;
import ro.rail.server.importer.ImportException;
import ro.rail.server.importer.ImportResult;
import ro.rail.server.importer.ImportService;
import ro.rail.server.importer.JsonImportReader;
import ro.rail.server.net.RailServer;
import ro.rail.server.report.DatabaseReportSource;
import ro.rail.server.report.MarkdownReportGenerator;
import ro.rail.server.report.PdfReportGenerator;
import ro.rail.server.report.ReportDataService;
import ro.rail.server.report.ReportService;
import ro.rail.server.service.ConflictResolver;
import ro.rail.server.service.DailyRunService;
import ro.rail.server.service.DatabaseConflictSource;
import ro.rail.server.service.DatabaseRunStore;
import ro.rail.server.service.DelayPropagator;
import ro.rail.server.service.NetworkService;
import ro.rail.server.service.SimulationService;
import ro.rail.server.service.SystemSimulationClock;

/**
 * Serverul asamblat: baza de date, serviciile, handlerele și socket-ul. Ordinea de pornire:
 * schema bazei, importul cerut ({@code --init} / {@code --reset}), administratorul inițial, încărcarea zilei
 * curente (cu verificarea conflictelor), apoi portul TCP.
 */
public final class ServerApp implements AutoCloseable {

    /** Pornirea nu e posibilă (date invalide, bază neinițializată, parametri greșiți); mesajul e pentru utilizator. */
    public static final class StartupException extends RuntimeException {
        public StartupException(String message) {
            super(message);
        }

        public StartupException(String message, Throwable cause) {
            super(message, cause);
        }
    }

    private static final Logger LOG = Logger.getLogger(ServerApp.class.getName());

    private final RailServer server;
    private final SimulationService simulation;
    private final SessionManager sessions;

    private ServerApp(RailServer server, SimulationService simulation, SessionManager sessions) {
        this.server = server;
        this.simulation = simulation;
        this.sessions = sessions;
    }

    /**
     * Pregătește totul, fără să deschidă încă portul.
     *
     * @throws StartupException dacă importul sau administratorul cerut nu se poate face ori baza nu e inițializată
     */
    public static ServerApp create(ServerConfig config, Clock clock) {
        Database db = openDatabase(config.dbFile());
        new SchemaInitializer(db).ensureSchema();

        JdbcStationDao stationDao = new JdbcStationDao(db);
        JdbcTrainDao trainDao = new JdbcTrainDao(db);
        JdbcTrainRunDao runDao = new JdbcTrainRunDao(db, trainDao);
        JdbcAppMetaDao metaDao = new JdbcAppMetaDao(db);
        JdbcUserDao userDao = new JdbcUserDao(db);
        DailyRunService dailyRuns = new DailyRunService(db, trainDao, runDao, metaDao);

        if (config.importMode() != null) {
            runImport(config, db, stationDao, trainDao, runDao, metaDao, clock);
        }

        PasswordHasher hasher = new PasswordHasher();
        try {
            AdminBootstrap.Outcome outcome = new AdminBootstrap(db, userDao, hasher)
                    .ensureInitialAdmin(config.admin());
            LOG.info(() -> "Administrator inițial: " + outcome);
        } catch (AdminBootstrap.BootstrapException e) {
            throw new StartupException(e.getMessage(), e);
        }

        if (dailyRuns.currentDate().isEmpty()) {
            throw new StartupException("Baza de date " + config.dbFile() + " nu este inițializată. "
                    + "Porniți serverul cu --init (primul start) sau --reset.");
        }
        List<User> users = db.inTransaction(userDao::findAll);
        if (users.stream().noneMatch(u -> u.role() == Role.ADMIN && u.active())) {
            LOG.warning("Nu există niciun administrator activ: nimeni nu va putea gestiona utilizatorii. "
                    + "Porniți cu --admin-user NUME --admin-password PAROLA.");
        }

        SimulationService simulation = new SimulationService(new DatabaseRunStore(db, dailyRuns, runDao),
                new SystemSimulationClock(clock), new DelayPropagator(), new ConflictResolver());
        simulation.start();
        int conflicts = simulation.refreshAfterChange().size(); // suprapunerile din orarul planificat
        if (conflicts > 0) {
            LOG.info(() -> "Orarul planificat avea " + conflicts + " conflict(e) de capacitate; au fost rezolvate.");
        }

        SessionManager sessions = new SessionManager();
        AuthorizationService authz = new AuthorizationService();
        AuthService auth = new AuthService(db, userDao, hasher, sessions);
        UserService userService = new UserService(db, userDao, hasher, sessions);
        NetworkService network = new NetworkService(db, stationDao, trainDao, runDao, dailyRuns,
                simulation::refreshAfterChange);

        // rapoartele se scriu în reports/, lângă fișierul bazei de date
        Path reportsDir = config.dbFile().toAbsolutePath().getParent().resolve("reports");
        ReportService reports = new ReportService(new ReportDataService(new DatabaseReportSource(db, dailyRuns)),
                List.of(new MarkdownReportGenerator(), new PdfReportGenerator()), reportsDir, clock);

        CommandDispatcher dispatcher = new CommandDispatcher(sessions, authz);
        ServerWiring.registerAll(dispatcher, auth, authz, userService, network, simulation,
                new DatabaseConflictSource(db), reports);
        List<Operation> missing = dispatcher.unregisteredOperations();
        if (!missing.isEmpty()) {
            LOG.warning("Operații încă fără handler (vor răspunde cu eroare): " + missing);
        }

        RailServer server = new RailServer(config.port(), config.maxClients(),
                config.idleTimeoutSeconds() * 1000, dispatcher);
        return new ServerApp(server, simulation, sessions);
    }

    private static Database openDatabase(Path file) {
        Path parent = file.toAbsolutePath().getParent();
        try {
            if (parent != null) {
                Files.createDirectories(parent);
            }
        } catch (IOException e) {
            throw new StartupException("Nu pot crea directorul bazei de date " + parent + ": " + e.getMessage(), e);
        }
        return new Database("jdbc:sqlite:" + file.toAbsolutePath());
    }

    private static void runImport(ServerConfig config, Database db, JdbcStationDao stationDao, JdbcTrainDao trainDao,
                                  JdbcTrainRunDao runDao, JdbcAppMetaDao metaDao, Clock clock) {
        try {
            var bundle = new JsonImportReader().readFile(config.dataFile());
            ImportResult result = new ImportService(db, stationDao, trainDao, runDao, metaDao,
                    new DataValidator(), clock).importBundle(bundle, config.importMode());
            LOG.info(() -> "Import din " + config.dataFile() + ": " + result.stations() + " gări, "
                    + result.trains() + " trenuri, " + result.runs() + " circulații.");
        } catch (ImportException e) {
            StringBuilder message = new StringBuilder(e.getMessage());
            e.errors().forEach(err -> message.append("\n  - ").append(err));
            throw new StartupException(message.toString(), e);
        }
    }

    /** Deschide portul și începe să accepte clienți. */
    public void start() throws IOException {
        server.start();
    }

    /** Portul pe care ascultă serverul (după {@link #start()}). */
    public int port() {
        return server.port();
    }

    public SimulationService simulation() {
        return simulation;
    }

    public SessionManager sessions() {
        return sessions;
    }

    @Override
    public void close() {
        server.close();
    }
}