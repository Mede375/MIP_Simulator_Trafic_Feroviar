package ro.rail.server.net;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketException;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.SynchronousQueue;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.logging.Level;
import java.util.logging.Logger;
import ro.rail.common.protocol.ErrorCode;
import ro.rail.common.protocol.MessageIO;
import ro.rail.common.protocol.Response;

/**
 * Serverul TCP: acceptă conexiuni și servește fiecare client pe un fir din pool ({@link ClientHandler}).
 *
 * <ul>
 *   <li>Cel mult {@code maxClients} clienți simultan; al (max+1)-lea primește un răspuns de eroare
 *       ({@code INTERNAL_ERROR}, "server ocupat") și conexiunea lui se închide.</li>
 *   <li>Un client care cade sau se deconectează nu afectează ceilalți clienți.</li>
 *   <li>{@link #stop()} oprește acceptarea, închide toate conexiunile (fiecare își invalidează sesiunea) și
 *       oprește firele.</li>
 * </ul>
 */
public final class RailServer implements AutoCloseable {

    public static final int DEFAULT_MAX_CLIENTS = 64;

    private static final Logger LOG = Logger.getLogger(RailServer.class.getName());

    private final int requestedPort;
    private final int maxClients;
    private final int idleTimeoutMillis;
    private final RequestProcessor processor;
    private final Set<ClientHandler> handlers = ConcurrentHashMap.newKeySet();
    private final AtomicLong nextConnectionId = new AtomicLong(1);

    private volatile ServerSocket serverSocket;
    private volatile ThreadPoolExecutor executor;
    private volatile Thread acceptThread;
    private volatile boolean running;

    public RailServer(int port, RequestProcessor processor) {
        this(port, DEFAULT_MAX_CLIENTS, 0, processor);
    }

    /**
     * @param port              portul TCP; 0 = un port liber ales de sistem (util în teste), vezi {@link #port()}
     * @param maxClients        numărul maxim de clienți simultani
     * @param idleTimeoutMillis după câte milisecunde fără nicio cerere se închide conexiunea; 0 = niciodată
     */
    public RailServer(int port, int maxClients, int idleTimeoutMillis, RequestProcessor processor) {
        if (port < 0 || port > 65535) {
            throw new IllegalArgumentException("Port invalid: " + port);
        }
        if (maxClients < 1) {
            throw new IllegalArgumentException("maxClients trebuie să fie >= 1");
        }
        if (idleTimeoutMillis < 0) {
            throw new IllegalArgumentException("idleTimeoutMillis nu poate fi negativ");
        }
        this.requestedPort = port;
        this.maxClients = maxClients;
        this.idleTimeoutMillis = idleTimeoutMillis;
        this.processor = Objects.requireNonNull(processor, "processor");
    }

    /** Pornește serverul: deschide portul și începe să accepte clienți. */
    public synchronized void start() throws IOException {
        if (running) {
            throw new IllegalStateException("Serverul rulează deja");
        }
        ServerSocket ss = new ServerSocket();
        try {
            ss.setReuseAddress(true);
            ss.bind(new InetSocketAddress(requestedPort));
        } catch (IOException e) {
            ss.close();
            throw e;
        }
        serverSocket = ss;
        executor = new ThreadPoolExecutor(0, maxClients, 30, TimeUnit.SECONDS, new SynchronousQueue<>(),
                new ClientThreadFactory());
        running = true;
        acceptThread = new Thread(this::acceptLoop, "rail-accept");
        acceptThread.start();
        LOG.info(() -> "Server pornit pe portul " + port() + " (maxim " + maxClients + " clienți)");
    }

    /** Portul pe care ascultă serverul (după {@link #start()}). */
    public int port() {
        ServerSocket ss = serverSocket;
        return ss == null ? requestedPort : ss.getLocalPort();
    }

    public boolean isRunning() {
        return running;
    }

    /** Numărul de clienți conectați acum. */
    public int activeConnections() {
        return handlers.size();
    }

    /** Oprește serverul. Se poate apela de mai multe ori. */
    public synchronized void stop() {
        if (!running) {
            return;
        }
        running = false;
        try {
            serverSocket.close();
        } catch (IOException ignored) {
            // se închide oricum
        }
        try {
            acceptThread.join(2000);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        for (ClientHandler h : List.copyOf(handlers)) {
            h.close();
        }
        executor.shutdown();
        try {
            if (!executor.awaitTermination(5, TimeUnit.SECONDS)) {
                executor.shutdownNow();
            }
        } catch (InterruptedException e) {
            executor.shutdownNow();
            Thread.currentThread().interrupt();
        }
        LOG.info("Server oprit");
    }

    @Override
    public void close() {
        stop();
    }

    private void acceptLoop() {
        while (running) {
            Socket socket;
            try {
                socket = serverSocket.accept();
            } catch (SocketException e) {
                if (running) {
                    LOG.log(Level.WARNING, "Eroare la acceptarea conexiunilor", e);
                }
                return;
            } catch (IOException e) {
                LOG.log(Level.WARNING, "Eroare la acceptarea unei conexiuni", e);
                continue;
            }
            dispatch(socket);
        }
    }

    private void dispatch(Socket socket) {
        ClientHandler handler;
        try {
            socket.setTcpNoDelay(true);
            if (idleTimeoutMillis > 0) {
                socket.setSoTimeout(idleTimeoutMillis);
            }
            handler = new ClientHandler(socket, nextConnectionId.getAndIncrement(), processor, handlers::remove);
        } catch (IOException e) {
            closeQuietly(socket);
            return;
        }
        handlers.add(handler);
        try {
            executor.execute(handler);
        } catch (RejectedExecutionException e) {
            handlers.remove(handler);
            reject(socket);
        }
    }

    private void reject(Socket socket) {
        LOG.warning("Server ocupat: conexiune refuzată");
        try {
            new MessageIO(socket.getInputStream(), socket.getOutputStream())
                    .send(Response.error(0, ErrorCode.INTERNAL_ERROR, "Server ocupat, încercați mai târziu"));
        } catch (IOException ignored) {
            // clientul a plecat deja
        } finally {
            closeQuietly(socket);
        }
    }

    private static void closeQuietly(Socket socket) {
        try {
            socket.close();
        } catch (IOException ignored) {
            // nimic de făcut
        }
    }

    private static final class ClientThreadFactory implements ThreadFactory {
        private final AtomicLong counter = new AtomicLong(1);

        @Override
        public Thread newThread(Runnable r) {
            Thread t = new Thread(r, "rail-client-" + counter.getAndIncrement());
            t.setDaemon(true);
            return t;
        }
    }
}