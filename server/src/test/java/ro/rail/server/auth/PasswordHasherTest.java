package ro.rail.server.auth;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.HexFormat;
import org.junit.jupiter.api.Test;

class PasswordHasherTest {

    private final PasswordHasher hasher = new PasswordHasher(1000);

    @Test
    void hashHasTheDocumentedFormatAndDoesNotContainThePassword() {
        String stored = hasher.hash("parola-secreta");

        String[] parts = stored.split("\\$");
        assertEquals(4, parts.length);
        assertEquals("pbkdf2", parts[0]);
        assertEquals("1000", parts[1]);
        assertFalse(stored.contains("parola-secreta"));
    }

    @Test
    void samePasswordGivesADifferentHashEveryTimeBecauseOfTheSalt() {
        assertNotEquals(hasher.hash("aceeasi"), hasher.hash("aceeasi"));
    }

    @Test
    void correctPasswordVerifiesAndWrongOnesDoNot() {
        String stored = hasher.hash("Parola#123");

        assertTrue(hasher.verify("Parola#123", stored));
        assertFalse(hasher.verify("parola#123", stored));
        assertFalse(hasher.verify("Parola#1234", stored));
        assertFalse(hasher.verify("", stored));
        assertFalse(hasher.verify(null, stored));
    }

    @Test
    void unicodePasswordsWork() {
        String stored = hasher.hash("Brașov-ăîșț-2026");

        assertTrue(hasher.verify("Brașov-ăîșț-2026", stored));
        assertFalse(hasher.verify("Brasov-aist-2026", stored));
    }

    @Test
    void verificationUsesTheIterationCountStoredWithTheHash() {
        String old = new PasswordHasher(1000).hash("parola");

        assertTrue(new PasswordHasher(2000).verify("parola", old));
    }

    @Test
    void matchesTheStandardPbkdf2HmacSha256TestVector() {
        byte[] key = HexFormat.of().parseHex("120fb6cffcf8b32c43e7225256c4f837a86548c92ccc35480805987cb70be17b");
        String stored = "pbkdf2$1$" + Base64.getEncoder().encodeToString("salt".getBytes(StandardCharsets.US_ASCII))
                + "$" + Base64.getEncoder().encodeToString(key);

        assertTrue(hasher.verify("password", stored));
        assertFalse(hasher.verify("Password", stored));
    }

    @Test
    void malformedStoredValuesNeverVerifyAndNeverThrow() {
        String[] bad = {null, "", "abc", "pbkdf2", "pbkdf2$1000$salt", "pbkdf2$x$c2FsdA$aGFzaA",
                "md5$1000$c2FsdA$aGFzaA", "pbkdf2$0$c2FsdA$aGFzaA", "pbkdf2$-5$c2FsdA$aGFzaA",
                "pbkdf2$2000000000$c2FsdA$aGFzaA", "pbkdf2$1000$$aGFzaA", "pbkdf2$1000$c2FsdA$",
                "pbkdf2$1000$***$aGFzaA", "pbkdf2$1000$c2FsdA$aGFzaA$extra"};
        for (String stored : bad) {
            assertFalse(hasher.verify("parola", stored), "valoare: " + stored);
        }
    }

    @Test
    void emptyPasswordCannotBeHashedAndBadIterationCountsAreRefused() {
        assertThrows(IllegalArgumentException.class, () -> hasher.hash(""));
        assertThrows(IllegalArgumentException.class, () -> hasher.hash(null));
        assertThrows(IllegalArgumentException.class, () -> new PasswordHasher(0));
        assertThrows(IllegalArgumentException.class, () -> new PasswordHasher(Integer.MAX_VALUE));
    }
}
