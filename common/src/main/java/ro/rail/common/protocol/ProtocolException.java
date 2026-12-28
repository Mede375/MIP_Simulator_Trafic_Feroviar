package ro.rail.common.protocol;

/**
 * Mesaj care încalcă protocolul (JSON invalid, câmp lipsă, linie prea lungă).
 *
 * <p>{@link #closeConnection()} este {@code true} doar când conexiunea nu mai poate fi folosită
 * (linie peste limită): atunci serverul închide socket-ul. Altfel răspunde cu {@code BAD_REQUEST}
 * și conexiunea rămâne deschisă. {@link #requestId()} este id-ul cererii, dacă s-a putut citi (altfel 0).
 */
public class ProtocolException extends RuntimeException {

    private final ErrorCode code;
    private final boolean closeConnection;
    private final long requestId;

    public ProtocolException(String message) {
        this(ErrorCode.BAD_REQUEST, message, false, 0L);
    }

    public ProtocolException(String message, long requestId) {
        this(ErrorCode.BAD_REQUEST, message, false, requestId);
    }

    public ProtocolException(ErrorCode code, String message, boolean closeConnection, long requestId) {
        super(message);
        this.code = code;
        this.closeConnection = closeConnection;
        this.requestId = requestId;
    }

    public ErrorCode code() {
        return code;
    }

    public boolean closeConnection() {
        return closeConnection;
    }

    public long requestId() {
        return requestId;
    }
}