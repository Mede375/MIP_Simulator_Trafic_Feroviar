package ro.rail.server.command;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonObject;
import java.net.InetAddress;
import java.net.Socket;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import ro.rail.common.model.Station;
import ro.rail.common.protocol.ErrorCode;
import ro.rail.common.protocol.MessageIO;
import ro.rail.common.protocol.Operation;
import ro.rail.common.protocol.Request;
import ro.rail.common.protocol.Response;
import ro.rail.server.dao.JdbcStationDao;
import ro.rail.server.dao.StationDao;
import ro.rail.server.db.Database;
import ro.rail.server.db.SchemaInitializer;
import ro.rail.server.net.RailServer;

/**
 * O comandă care scrie în mai multe locuri rulează într-o singură tranzacție: după eroare sau după ce clientul
 * a căzut, în baza de date rămâne fie tot, fie nimic. Folosește un server real și o bază SQLite temporară.
 */
class CommandAtomicityTest {

    private static final class FakeSessions implements SessionValidator {
        final Set<String> active = ConcurrentHashMap.newKeySet();
        final List<String> invalidated = new CopyOnWriteArrayList<>();

        @Override
        public boolean isValid(String token) {
            return active.contains(token);
        }

        @Override
        public void invalidate(String token) {
            invalidated.add(token);
            active.remove(token);
        }
    }

    @TempDir
    Path dir;

    private Database db;
    private StationDao stationDao;
    private FakeSessions sessions;
    private CommandDispatcher dispatcher;
    private RailServer server;
    private Socket socket;
    private MessageIO io;
    private String token;

    @BeforeEach
    void setUp() throws Exception {
        db = new Database("jdbc:sqlite:" + dir.resolve("rail.db"));
        new SchemaInitializer(db).ensureSchema();
        stationDao = new JdbcStationDao(db);
        sessions = new FakeSessions();
        dispatcher = new CommandDispatcher(sessions);
        dispatcher.register(Operation.LOGIN, (r, c) -> {
            String t = "tok-" + c.id();
            sessions.active.add(t);
            c.setAttribute(CommandDispatcher.TOKEN_ATTRIBUTE, t);
            JsonObject data = new JsonObject();
            data.addProperty("token", t);
            return data;
        });
        server = new RailServer(0, 8, 0, dispatcher);
        server.start();

        socket = new Socket(InetAddress.getLoopbackAddress(), server.port());
        socket.setSoTimeout(5000);
        io = new MessageIO(socket.getInputStream(), socket.getOutputStream());
        io.send(new Request(1, Operation.LOGIN, null, null));
        token = io.receiveResponse().data().get("token").getAsString();
    }

    @AfterEach
    void tearDown() throws Exception {
        socket.close();
        server.stop();
    }

    private List<Station> stations() {
        return db.inTransaction(() -> stationDao.findAll());
    }

    private static boolean waitFor(BooleanSupplier condition) throws InterruptedException {
        long end = System.currentTimeMillis() + 5000;
        while (System.currentTimeMillis() < end) {
            if (condition.getAsBoolean()) {
                return true;
            }
            Thread.sleep(10);
        }
        return condition.getAsBoolean();
    }

    /** Comandă cu doi pași: inserează gara A, apoi (după {@code between}) gara B, totul într-o tranzacție. */
    private void registerTwoStepCommand(Runnable between) {
        dispatcher.register(Operation.CREATE_STATION, (r, c) -> {
            db.inTransaction(() -> {
                stationDao.insert(new Station("AAA", "Gara A", 2));
                between.run();
                stationDao.insert(new Station("BBB", "Gara B", 2));
                return null;
            });
            return null;
        });
    }

    @Test
    void successfulCommandStoresBothSteps() throws Exception {
        registerTwoStepCommand(() -> { });

        io.send(new Request(2, Operation.CREATE_STATION, token, null));

        assertTrue(io.receiveResponse().isOk());
        assertEquals(2, stations().size());
    }

    @Test
    void commandThatFailsBetweenTheStepsLeavesNothingBehind() throws Exception {
        registerTwoStepCommand(() -> {
            throw CommandException.validation("eșec după primul pas");
        });

        io.send(new Request(2, Operation.CREATE_STATION, token, null));
        Response r = io.receiveResponse();

        assertEquals(ErrorCode.VALIDATION, r.code());
        assertEquals(0, stations().size(), "primul pas trebuie anulat (rollback)");
    }

    @Test
    void clientDisconnectingDuringACommandLeavesAllOrNothingAndEndsTheSession() throws Exception {
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        registerTwoStepCommand(() -> {
            started.countDown();
            try {
                release.await(5, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });

        io.send(new Request(2, Operation.CREATE_STATION, token, null));
        assertTrue(started.await(5, TimeUnit.SECONDS));
        socket.close();
        release.countDown();

        assertTrue(waitFor(() -> sessions.invalidated.contains(token)));
        assertEquals(2, stations().size(), "comanda pornită s-a încheiat întreagă, nu pe jumătate");
    }

    @Test
    void clientDisconnectingDuringAFailingCommandLeavesNothing() throws Exception {
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        registerTwoStepCommand(() -> {
            started.countDown();
            try {
                release.await(5, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            throw CommandException.validation("eșec după deconectare");
        });

        io.send(new Request(2, Operation.CREATE_STATION, token, null));
        assertTrue(started.await(5, TimeUnit.SECONDS));
        socket.close();
        release.countDown();

        assertTrue(waitFor(() -> sessions.invalidated.contains(token)));
        assertEquals(0, stations().size());
    }
}