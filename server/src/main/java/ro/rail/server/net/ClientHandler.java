package ro.rail.server.net;

import java.io.Closeable;
import java.io.IOException;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import java.util.logging.Level;
import java.util.logging.Logger;
import ro.rail.common.protocol.ErrorCode;
import ro.rail.common.protocol.MessageIO;
import ro.rail.common.protocol.ProtocolException;
import ro.rail.common.protocol.Request;
import ro.rail.common.protocol.Response;

/**
 * Servește un client pe firul lui: citește cereri, le dă lui {@link RequestProcessor} și scrie răspunsurile.
 *
 * <ul>
 *   <li>JSON invalid / operație necunoscută: răspuns {@code BAD_REQUEST}, conexiunea rămâne deschisă.</li>
 *   <li>Linie peste limită: răspuns {@code BAD_REQUEST} și conexiunea se închide.</li>
 *   <li>Excepție neprevăzută în procesare: răspuns {@code INTERNAL_ERROR}, conexiunea rămâne deschisă.</li>
 *   <li>Răspuns mai mare decât limita de mesaj: {@code INTERNAL_ERROR} cu id-ul cererii, conexiunea rămâne deschisă.</li>
 *   <li>Client căzut, închis brusc sau fără activitate (timeout): conexiunea se încheie, fără efect asupra
 *       celorlalți clienți; {@link RequestProcessor#onDisconnect} se apelează exact o dată.</li>
 *   <li>Răspunsul poartă mereu id-ul cererii căreia îi răspunde.</li>
 * </ul>
 */
public final class ClientHandler implements Runnable, Closeable {

    private static final Logger LOG = Logger.getLogger(ClientHandler.class.getName());

    private final Socket socket;
    private final ClientConnection connection;
    private final RequestProcessor processor;
    private final Consumer<ClientHandler> onFinished;
    private final AtomicBoolean closed = new AtomicBoolean();

    public ClientHandler(Socket socket, long id, RequestProcessor processor, Consumer<ClientHandler> onFinished) {
        this.socket = Objects.requireNonNull(socket, "socket");
        this.processor = Objects.requireNonNull(processor, "processor");
        this.onFinished = Objects.requireNonNull(onFinished, "onFinished");
        this.connection = new ClientConnection(id, String.valueOf(socket.getRemoteSocketAddress()));
    }

    public ClientConnection connection() {
        return connection;
    }

    @Override
    public void run() {
        LOG.info(() -> "Client conectat: " + connection);
        try {
            MessageIO io = new MessageIO(socket.getInputStream(), socket.getOutputStream());
            serve(io);
        } catch (SocketTimeoutException e) {
            LOG.info(() -> "Inactivitate, conexiune închisă: " + connection);
        } catch (IOException e) {
            LOG.log(Level.FINE, "Conexiune întreruptă: " + connection, e);
        } finally {
            finish();
        }
    }

    private void serve(MessageIO io) throws IOException {
        while (!closed.get()) {
            Request request;
            try {
                request = io.receiveRequest();
            } catch (ProtocolException e) {
                io.send(Response.error(e.requestId(), e.code(), e.getMessage()));
                if (e.closeConnection()) {
                    LOG.warning(() -> "Protocol încălcat, conexiune închisă: " + connection + ": " + e.getMessage());
                    return;
                }
                continue;
            }
            if (request == null) {
                return; // clientul a închis conexiunea
            }
            reply(io, handle(request));
        }
    }

    /**
     * Trimite răspunsul. Dacă depășește limita de mesaj, clientul primește {@code INTERNAL_ERROR} cu același id
     * (nu se trimite nimic parțial), iar conexiunea rămâne deschisă.
     */
    private void reply(MessageIO io, Response response) throws IOException {
        try {
            io.send(response);
        } catch (ProtocolException e) {
            LOG.warning(() -> "Răspuns prea mare pentru " + connection + ": " + e.getMessage());
            io.send(Response.error(response.id(), ErrorCode.INTERNAL_ERROR,
                    "Răspunsul depășește limita de " + io.maxLineBytes() + " de octeți"));
        }
    }

    private Response handle(Request request) {
        Response response;
        try {
            response = processor.process(request, connection);
        } catch (RuntimeException e) {
            LOG.log(Level.SEVERE, "Eroare neprevăzută la procesarea " + request.op() + " pentru " + connection, e);
            return Response.error(request.id(), ErrorCode.INTERNAL_ERROR, "Eroare internă a serverului");
        }
        if (response == null) {
            LOG.severe(() -> "Procesorul a întors null pentru " + request.op());
            return Response.error(request.id(), ErrorCode.INTERNAL_ERROR, "Eroare internă a serverului");
        }
        if (response.id() != request.id()) {
            return new Response(request.id(), response.status(), response.code(), response.message(), response.data());
        }
        return response;
    }

    /** Închide socketul; firul care citește primește imediat o excepție și se încheie. Idempotent. */
    @Override
    public void close() {
        if (closed.compareAndSet(false, true)) {
            try {
                socket.close();
            } catch (IOException ignored) {
                // se închide oricum
            }
        }
    }

    private void finish() {
        close();
        try {
            processor.onDisconnect(connection);
        } catch (RuntimeException e) {
            LOG.log(Level.WARNING, "Eroare la încheierea conexiunii " + connection, e);
        } finally {
            onFinished.accept(this);
            LOG.info(() -> "Client deconectat: " + connection);
        }
    }
}