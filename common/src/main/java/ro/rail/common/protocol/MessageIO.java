package ro.rail.common.protocol;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.Objects;

/**
 * Delimitarea mesajelor pe un socket: un obiect JSON pe linie, UTF-8, terminat cu {@code \n}, cel mult
 * {@code maxLineBytes} octeți pe linie (implicit 64 KB).
 *
 * <ul>
 *   <li>{@code receive*} întoarce {@code null} când cealaltă parte a închis conexiunea (la sfârșitul
 *       fluxului sau cu o linie neterminată, care nu e o comandă completă).</li>
 *   <li>Linie peste limită: {@link ProtocolException} cu {@code closeConnection() == true}; conexiunea
 *       nu mai poate fi resincronizată și trebuie închisă.</li>
 *   <li>UTF-8 invalid: {@link ProtocolException} (BAD_REQUEST), conexiunea rămâne deschisă.</li>
 *   <li>{@code send} este sincronizat: mai multe fire pot scrie pe același flux fără să amestece liniile.</li>
 * </ul>
 */
public final class MessageIO {

    public static final int DEFAULT_MAX_LINE_BYTES = 64 * 1024;

    private final InputStream in;
    private final OutputStream out;
    private final int maxLineBytes;
    private final Object writeLock = new Object();

    public MessageIO(InputStream in, OutputStream out) {
        this(in, out, DEFAULT_MAX_LINE_BYTES);
    }

    public MessageIO(InputStream in, OutputStream out, int maxLineBytes) {
        if (maxLineBytes < 1) {
            throw new IllegalArgumentException("Lungimea maximă trebuie să fie pozitivă");
        }
        this.in = new BufferedInputStream(Objects.requireNonNull(in, "in"));
        this.out = Objects.requireNonNull(out, "out");
        this.maxLineBytes = maxLineBytes;
    }

    public int maxLineBytes() {
        return maxLineBytes;
    }

    /** Citește o linie (fără {@code \n} și fără {@code \r} final) sau {@code null} la închiderea conexiunii. */
    public String receiveLine() throws IOException {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        int b;
        while ((b = in.read()) != -1) {
            if (b == '\n') {
                return decode(buffer.toByteArray());
            }
            if (buffer.size() >= maxLineBytes) {
                throw new ProtocolException(ErrorCode.BAD_REQUEST,
                        "Linia depășește " + maxLineBytes + " de octeți", true, 0L);
            }
            buffer.write(b);
        }
        return null;
    }

    /** Citește o cerere; {@code null} la închiderea conexiunii. */
    public Request receiveRequest() throws IOException {
        String line = receiveLine();
        return line == null ? null : Request.fromJson(line);
    }

    /** Citește un răspuns; {@code null} la închiderea conexiunii. */
    public Response receiveResponse() throws IOException {
        String line = receiveLine();
        return line == null ? null : Response.fromJson(line);
    }

    public void send(Request request) throws IOException {
        sendLine(request.toJson());
    }

    public void send(Response response) throws IOException {
        sendLine(response.toJson());
    }

    private void sendLine(String json) throws IOException {
        byte[] bytes = json.getBytes(StandardCharsets.UTF_8);
        if (bytes.length > maxLineBytes) {
            throw new ProtocolException(ErrorCode.INTERNAL_ERROR,
                    "Mesajul are " + bytes.length + " octeți, peste limita de " + maxLineBytes, false, 0L);
        }
        synchronized (writeLock) {
            out.write(bytes);
            out.write('\n');
            out.flush();
        }
    }

    private static String decode(byte[] bytes) {
        int length = bytes.length;
        if (length > 0 && bytes[length - 1] == '\r') {
            length--;
        }
        try {
            return StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(bytes, 0, length))
                    .toString();
        } catch (CharacterCodingException e) {
            throw new ProtocolException("Mesaj care nu este UTF-8 valid");
        }
    }
}