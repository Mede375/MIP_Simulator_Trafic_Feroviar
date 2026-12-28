package ro.rail.common.protocol;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonObject;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;

class MessageIOTest {

    private static MessageIO reading(String text) {
        return new MessageIO(new ByteArrayInputStream(text.getBytes(StandardCharsets.UTF_8)),
                new ByteArrayOutputStream());
    }

    private static MessageIO reading(byte[] bytes, int max) {
        return new MessageIO(new ByteArrayInputStream(bytes), new ByteArrayOutputStream(), max);
    }

    @Test
    void sendsOneJsonObjectPerLineTerminatedWithNewline() throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        MessageIO io = new MessageIO(new ByteArrayInputStream(new byte[0]), out);

        io.send(Response.ok(1, null));
        io.send(Response.error(2, ErrorCode.NOT_FOUND, "Gară inexistentă"));

        String[] lines = out.toString(StandardCharsets.UTF_8).split("\n");
        assertEquals(2, lines.length);
        assertTrue(out.toString(StandardCharsets.UTF_8).endsWith("\n"));
        assertEquals(1, Response.fromJson(lines[0]).id());
        assertEquals("Gară inexistentă", Response.fromJson(lines[1]).message());
    }

    @Test
    void receivesSeveralRequestsInOrderAndThenNullAtTheEnd() throws IOException {
        MessageIO io = reading("{\"id\":1,\"op\":\"LOGIN\"}\n{\"id\":2,\"op\":\"LOGOUT\"}\n");

        assertEquals(1, io.receiveRequest().id());
        assertEquals(Operation.LOGOUT, io.receiveRequest().op());
        assertNull(io.receiveRequest());
    }

    @Test
    void sendThenReceiveWorksThroughTheWire() throws IOException {
        ByteArrayOutputStream wire = new ByteArrayOutputStream();
        JsonObject params = new JsonObject();
        params.addProperty("name", "Brașov");
        Request request = new Request(5, Operation.CREATE_STATION, "t", params);
        new MessageIO(new ByteArrayInputStream(new byte[0]), wire).send(request);

        MessageIO receiver = new MessageIO(new ByteArrayInputStream(wire.toByteArray()), new ByteArrayOutputStream());

        assertEquals(request, receiver.receiveRequest());
    }

    @Test
    void windowsLineEndingsAreAccepted() throws IOException {
        assertEquals("abc", reading("abc\r\n").receiveLine());
    }

    @Test
    void emptyStreamAndUnterminatedLineMeanDisconnected() throws IOException {
        assertNull(reading("").receiveLine());
        assertNull(reading("{\"id\":1,\"op\":\"LOGIN\"}").receiveLine());
    }

    @Test
    void lineOfExactlyTheMaximumIsAccepted() throws IOException {
        byte[] bytes = ("a".repeat(10) + "\n").getBytes(StandardCharsets.UTF_8);

        assertEquals("a".repeat(10), reading(bytes, 10).receiveLine());
    }

    @Test
    void lineOverTheMaximumClosesTheConnection() {
        byte[] bytes = ("a".repeat(11) + "\n").getBytes(StandardCharsets.UTF_8);

        ProtocolException e = assertThrows(ProtocolException.class, () -> reading(bytes, 10).receiveLine());

        assertTrue(e.closeConnection());
        assertEquals(ErrorCode.BAD_REQUEST, e.code());
    }

    @Test
    void defaultLimitIs64Kilobytes() throws IOException {
        assertEquals(65536, MessageIO.DEFAULT_MAX_LINE_BYTES);
        byte[] ok = ("x".repeat(65536) + "\n").getBytes(StandardCharsets.UTF_8);
        byte[] tooLong = ("x".repeat(65537) + "\n").getBytes(StandardCharsets.UTF_8);

        assertEquals(65536, reading(ok, MessageIO.DEFAULT_MAX_LINE_BYTES).receiveLine().length());
        assertThrows(ProtocolException.class, () -> reading(tooLong, MessageIO.DEFAULT_MAX_LINE_BYTES).receiveLine());
    }

    @Test
    void invalidUtf8IsBadRequestAndKeepsTheConnection() {
        byte[] bytes = {'{', (byte) 0xC3, (byte) 0x28, '}', '\n'};

        ProtocolException e = assertThrows(ProtocolException.class, () -> reading(bytes, 100).receiveLine());

        assertFalse(e.closeConnection());
    }

    @Test
    void invalidJsonLineIsBadRequestAndTheNextLineStillReads() throws IOException {
        MessageIO io = reading("nu este json\n{\"id\":3,\"op\":\"LOGOUT\"}\n");

        ProtocolException e = assertThrows(ProtocolException.class, io::receiveRequest);
        assertFalse(e.closeConnection());
        assertEquals(3, io.receiveRequest().id());
    }

    @Test
    void messageLargerThanTheLimitIsNotSent() {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        MessageIO io = new MessageIO(new ByteArrayInputStream(new byte[0]), out, 30);
        JsonObject data = new JsonObject();
        data.addProperty("text", "x".repeat(100));

        assertThrows(ProtocolException.class, () -> io.send(Response.ok(1, data)));
        assertEquals(0, out.size());
    }

    @Test
    void nonPositiveLimitIsRejected() {
        assertThrows(IllegalArgumentException.class,
                () -> new MessageIO(new ByteArrayInputStream(new byte[0]), new ByteArrayOutputStream(), 0));
    }
}