package ro.rail.client.net;

/**
 * Comunicarea cu serverul a eșuat. {@link #connectionLost()} este {@code true} când conexiunea nu mai poate fi
 * folosită (serverul s-a oprit, rețeaua a căzut, răspunsul nu a venit la timp); clientul trebuie să se
 * reconecteze. Este {@code false} doar când cererea nu a plecat deloc (de exemplu e prea mare), iar conexiunea
 * rămâne bună.
 */
public class ServerConnectionException extends Exception {

    private final boolean connectionLost;

    public ServerConnectionException(String message, boolean connectionLost) {
        super(message);
        this.connectionLost = connectionLost;
    }

    public ServerConnectionException(String message, boolean connectionLost, Throwable cause) {
        super(message, cause);
        this.connectionLost = connectionLost;
    }

    public boolean connectionLost() {
        return connectionLost;
    }
}