package ro.rail.client.net;

import com.google.gson.JsonObject;
import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import ro.rail.common.protocol.MessageIO;
import ro.rail.common.protocol.Request;

/** Server de test: acceptă o conexiune și răspunde cererilor după un comportament dat. */
public final class FakeServer implements AutoCloseable {

    /** Ce face serverul cu o cerere primită; întoarce {@code false} ca să închidă conexiunea. */
    @FunctionalInterface
    public interface Behavior {
        boolean handle(Request request, MessageIO io, Socket socket) throws Exception;
    }

    private final ServerSocket serverSocket;
    private final Thread thread;
    private final List<Request> received = Collections.synchronizedList(new ArrayList<>());
    private volatile Socket client;

    public FakeServer(Behavior behavior) throws IOException {
        serverSocket = new ServerSocket(0, 1, InetAddress.getLoopbackAddress());
        thread = new Thread(() -> serve(behavior), "fake-server");
        thread.setDaemon(true);
        thread.start();
    }

    /** Răspunde OK la orice, cu {@code {"echo":"OPERAȚIA"}}. */
    public static Behavior echo() {
        return (request, io, socket) -> {
            JsonObject data = new JsonObject();
            data.addProperty("echo", request.op().name());
            io.send(ro.rail.common.protocol.Response.ok(request.id(), data));
            return true;
        };
    }

    private void serve(Behavior behavior) {
        try (Socket socket = serverSocket.accept()) {
            client = socket;
            MessageIO io = new MessageIO(socket.getInputStream(), socket.getOutputStream());
            Request request;
            while ((request = io.receiveRequest()) != null) {
                received.add(request);
                if (!behavior.handle(request, io, socket)) {
                    return;
                }
            }
        } catch (Exception ignored) {
            // testul se încheie
        }
    }

    public int port() {
        return serverSocket.getLocalPort();
    }

    public List<Request> received() {
        synchronized (received) {
            return new ArrayList<>(received);
        }
    }

    @Override
    public void close() throws IOException {
        serverSocket.close();
        Socket c = client;
        if (c != null) {
            c.close();
        }
    }
}