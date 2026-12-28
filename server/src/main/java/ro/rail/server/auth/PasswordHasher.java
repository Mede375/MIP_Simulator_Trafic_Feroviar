package ro.rail.server.auth;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.security.spec.InvalidKeySpecException;
import java.util.Arrays;
import java.util.Base64;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;

/**
 * Hash de parolă cu sare, prin PBKDF2 (HMAC-SHA256). Parola nu se păstrează niciodată în clar.
 *
 * <p>Formatul stocat este {@code pbkdf2$<iterații>$<sare>$<hash>}, cu sarea și hash-ul în Base64.
 * Numărul de iterații se citește din valoarea stocată, deci hash-urile vechi rămân valide dacă
 * se mărește {@link #DEFAULT_ITERATIONS}. Clasa e sigură la acces concurent.
 */
public final class PasswordHasher {

    public static final int DEFAULT_ITERATIONS = 120_000;

    private static final String PREFIX = "pbkdf2";
    private static final String ALGORITHM = "PBKDF2WithHmacSHA256";
    private static final int SALT_BYTES = 16;
    private static final int KEY_BYTES = 32;
    private static final int MAX_ITERATIONS = 5_000_000;
    private static final int MAX_STORED_KEY_BYTES = 64;

    private final int iterations;
    private final SecureRandom random = new SecureRandom();

    public PasswordHasher() {
        this(DEFAULT_ITERATIONS);
    }

    /** Număr mai mic de iterații doar pentru teste rapide. */
    public PasswordHasher(int iterations) {
        if (iterations < 1 || iterations > MAX_ITERATIONS) {
            throw new IllegalArgumentException("Număr de iterații invalid: " + iterations);
        }
        this.iterations = iterations;
    }

    /** @return valoarea de stocat în {@code app_user.password_hash}; o sare nouă la fiecare apel */
    public String hash(String password) {
        if (password == null || password.isEmpty()) {
            throw new IllegalArgumentException("Parola nu poate fi goală");
        }
        byte[] salt = new byte[SALT_BYTES];
        random.nextBytes(salt);
        byte[] key = derive(password, salt, iterations, KEY_BYTES);
        Base64.Encoder encoder = Base64.getEncoder().withoutPadding();
        return PREFIX + "$" + iterations + "$" + encoder.encodeToString(salt) + "$" + encoder.encodeToString(key);
    }

    /**
     * Compară în timp constant. O valoare stocată cu format greșit nu verifică nicio parolă (întoarce
     * {@code false}, nu aruncă excepție).
     */
    public boolean verify(String password, String stored) {
        if (password == null || password.isEmpty() || stored == null) {
            return false;
        }
        String[] parts = stored.split("\\$", -1);
        if (parts.length != 4 || !PREFIX.equals(parts[0])) {
            return false;
        }
        int storedIterations;
        byte[] salt;
        byte[] expected;
        try {
            storedIterations = Integer.parseInt(parts[1]);
            salt = Base64.getDecoder().decode(parts[2].getBytes(StandardCharsets.US_ASCII));
            expected = Base64.getDecoder().decode(parts[3].getBytes(StandardCharsets.US_ASCII));
        } catch (IllegalArgumentException e) {
            return false;
        }
        if (storedIterations < 1 || storedIterations > MAX_ITERATIONS
                || salt.length == 0 || expected.length == 0 || expected.length > MAX_STORED_KEY_BYTES) {
            return false;
        }
        byte[] actual = derive(password, salt, storedIterations, expected.length);
        return MessageDigest.isEqual(expected, actual);
    }

    private static byte[] derive(String password, byte[] salt, int iterations, int keyBytes) {
        char[] chars = password.toCharArray();
        PBEKeySpec spec = new PBEKeySpec(chars, salt, iterations, keyBytes * 8);
        try {
            return SecretKeyFactory.getInstance(ALGORITHM).generateSecret(spec).getEncoded();
        } catch (NoSuchAlgorithmException | InvalidKeySpecException e) {
            throw new IllegalStateException("PBKDF2 nu este disponibil în această mașină virtuală Java", e);
        } finally {
            spec.clearPassword();
            Arrays.fill(chars, '\0');
        }
    }
}