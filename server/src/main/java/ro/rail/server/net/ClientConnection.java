package ro.rail.server.net;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Starea unei conexiuni de client: un id unic, adresa și atribute libere pe care {@link RequestProcessor}
 * le poate folosi (de exemplu tokenul sesiunii, ca să-l invalideze la {@code onDisconnect}).
 */
public final class ClientConnection {

    private final long id;
    private final String remoteAddress;
    private final Map<String, Object> attributes = new ConcurrentHashMap<>();

    public ClientConnection(long id, String remoteAddress) {
        this.id = id;
        this.remoteAddress = remoteAddress;
    }

    public long id() {
        return id;
    }

    public String remoteAddress() {
        return remoteAddress;
    }

    public void setAttribute(String key, Object value) {
        if (value == null) {
            attributes.remove(key);
        } else {
            attributes.put(key, value);
        }
    }

    public Object attribute(String key) {
        return attributes.get(key);
    }

    @Override
    public String toString() {
        return "conexiunea " + id + " (" + remoteAddress + ")";
    }
}