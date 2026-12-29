package ro.rail.client.net;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.util.HashSet;
import java.util.Objects;
import java.util.Set;
import ro.rail.common.protocol.ErrorCode;
import ro.rail.common.protocol.MessageIO;
import ro.rail.common.protocol.Operation;
import ro.rail.common.protocol.ProtocolException;
import ro.rail.common.protocol.Request;
import ro.rail.common.protocol.Response;

/**
 * Conexiunea clientului la server: trimite cereri, citește răspunsurile și ține tokenul sesiunii.
 *
 * <ul>
 *   <li>Cererile primesc id-uri crescătoare; răspunsul trebuie să poarte același id.</li>
 *   <li>Tokenul se memorează la {@code LOGIN} reușit, se trimite automat la fiecare cerere și se șterge la
 *       {@code LOGOUT} sau când serverul spune că sesiunea nu mai e valabilă ({@code AUTH_REQUIRED}).</li>
 *   <li>Deconectarea serverului, o eroare de rețea, un răspuns care nu vine în timp sau un răspuns stricat
 *       închid conexiunea și se raportează ca {@link ServerConnectionException} cu
 *       {@link ServerConnectionException#connectionLost()} {@code true}, niciodată ca excepție necontrolată.</li>
 *   <li>Un singur fir folosește conexiunea la un moment dat (cererile sunt sincronizate).</li>
 * </ul>
 */
public final class ServerConnection implements AutoCloseable {

    public static final int DEFAULT_CONNECT_TIMEOUT_MILLIS = 5_000;
    public static final int DEFAULT_READ_TIMEOUT_MILLIS = 15_000;

    private final String host;
    private final int port;
    private final Socket socket;
    private final MessageIO io;
    private long nextId = 1;
    private String token;
    private String username;
    private String role;
    private Set<String> permissions = Set.of();
    private volatile boolean open = true;

    private ServerConnection(String host, int port, Socket socket) throws IOException {
        this.host = host;
        this.port = port;
        this.socket = socket;
        this.io = new MessageIO(socket.getInputStream(), socket.getOutputStream());
    }

    public static ServerConnection connect(String host, int port) throws ServerConnectionException {
        return connect(host, port, DEFAULT_CONNECT_TIMEOUT_MILLIS, DEFAULT_READ_TIMEOUT_MILLIS);
    }

    /**
     * @throws ServerConnectionException dacă serverul nu poate fi găsit sau nu răspunde (connectionLost = true)
     */
    public static ServerConnection connect(String host, int port, int connectTimeoutMillis, int readTimeoutMillis)
            throws ServerConnectionException {
        Objects.requireNonNull(host, "host");
        Socket socket = new Socket();
        try {
            socket.connect(new InetSocketAddress(host, port), connectTimeoutMillis);
            socket.setSoTimeout(readTimeoutMillis);
            return new ServerConnection(host, port, socket);
        } catch (IOException | IllegalArgumentException e) {
            closeQuietly(socket);
            throw new ServerConnectionException(
                    "Nu mă pot conecta la " + host + ":" + port + " (" + reason(e) + "). Serverul rulează?", true, e);
        }
    }

    public String host() {
        return host;
    }

    public int port() {
        return port;
    }

    public boolean isOpen() {
        return open;
    }

    /** Tokenul sesiunii sau {@code null} dacă nu e nimeni autentificat. */
    public synchronized String token() {
        return token;
    }

    public synchronized boolean isLoggedIn() {
        return token != null;
    }

    public synchronized String username() {
        return username;
    }

    public synchronized String role() {
        return role;
    }

    /** Permisiunile primite de la server la autentificare (doar pentru a arăta meniul potrivit; serverul le verifică oricum). */
    public synchronized Set<String> permissions() {
        return permissions;
    }

    public synchronized boolean hasPermission(String permission) {
        return permissions.contains(permission);
    }

    /**
     * Trimite o cerere și așteaptă răspunsul. Un răspuns de eroare al serverului (de exemplu {@code VALIDATION})
     * nu este excepție: se întoarce ca {@link Response} cu {@code isOk() == false}.
     *
     * @throws ServerConnectionException dacă conexiunea e închisă sau cade în timpul cererii
     */
    public synchronized Response send(Operation operation, JsonObject params) throws ServerConnectionException {
        Objects.requireNonNull(operation, "operation");
        if (!open) {
            throw new ServerConnectionException("Nu sunteți conectat la server", true);
        }
        long id = nextId++;
        Request request = new Request(id, operation, token, params);
        try {
            io.send(request);
        } catch (ProtocolException e) {
            // cererea nu a plecat (prea mare): conexiunea rămâne bună
            throw new ServerConnectionException("Cererea nu poate fi trimisă: " + e.getMessage(), false, e);
        } catch (IOException e) {
            throw lost("Conexiunea cu serverul s-a pierdut la trimitere (" + reason(e) + ")", e);
        }

        Response response;
        try {
            response = io.receiveResponse();
        } catch (SocketTimeoutException e) {
            throw lost("Serverul nu a răspuns la timp", e);
        } catch (IOException e) {
            throw lost("Conexiunea cu serverul s-a pierdut (" + reason(e) + ")", e);
        } catch (ProtocolException e) {
            throw lost("Răspuns invalid de la server: " + e.getMessage(), e);
        }
        if (response == null) {
            throw lost("Serverul a închis conexiunea", null);
        }
        if (response.id() != id) {
            throw lost("Răspuns nepotrivit de la server (id " + response.id() + " în loc de " + id + ")", null);
        }
        remember(operation, request.token(), response);
        return response;
    }

    private void remember(Operation operation, String sentToken, Response response) {
        if (response.isOk()) {
            if (operation == Operation.LOGIN && response.data() != null && response.data().has("token")) {
                token = response.data().get("token").getAsString();
                username = text(response.data(), "username");
                role = text(response.data(), "role");
                permissions = readPermissions(response.data());
            } else if (operation == Operation.LOGOUT) {
                forgetSession();
            }
        } else if (response.code() == ErrorCode.AUTH_REQUIRED && sentToken != null) {
            forgetSession(); // sesiunea a expirat sau a fost invalidată pe server
        }
    }

    private void forgetSession() {
        token = null;
        username = null;
        role = null;
        permissions = Set.of();
    }

    private static Set<String> readPermissions(JsonObject data) {
        Set<String> result = new HashSet<>();
        JsonElement e = data.get("permissions");
        if (e != null && e.isJsonArray()) {
            e.getAsJsonArray().forEach(p -> result.add(p.getAsString()));
        }
        return Set.copyOf(result);
    }

    private static String text(JsonObject o, String key) {
        return o.has(key) && !o.get(key).isJsonNull() ? o.get(key).getAsString() : null;
    }

    private ServerConnectionException lost(String message, Throwable cause) {
        close();
        return new ServerConnectionException(message, true, cause);
    }

    @Override
    public synchronized void close() {
        open = false;
        forgetSession();
        closeQuietly(socket);
    }

    private static void closeQuietly(Socket s) {
        try {
            s.close();
        } catch (IOException ignored) {
            // nimic de făcut
        }
    }

    private static String reason(Exception e) {
        return e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
    }
}