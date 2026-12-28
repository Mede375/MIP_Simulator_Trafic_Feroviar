package ro.rail.server.auth;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import ro.rail.common.model.Role;
import ro.rail.common.model.User;

class SessionManagerTest {

    private final SessionManager sessions = new SessionManager();

    private static User user(long id, String name, Role role) {
        return new User(id, name, "pbkdf2$1$c2FsdA$aGFzaA", role, true, "2026-12-01T10:00:00Z");
    }

    @Test
    void createdSessionCarriesTheIdentityAndAFindableToken() {
        Session s = sessions.create(user(3, "maria", Role.OPERATOR));

        assertEquals(3, s.userId());
        assertEquals("maria", s.username());
        assertEquals(Role.OPERATOR, s.role());
        assertEquals(s, sessions.find(s.token()).orElseThrow());
        assertTrue(sessions.isValid(s.token()));
        assertEquals(1, sessions.activeCount());
    }

    @Test
    void tokensAreLongAndDifferentForEverySession() {
        User u = user(1, "ana", Role.VIEWER);

        Session a = sessions.create(u);
        Session b = sessions.create(u);

        assertNotEquals(a.token(), b.token());
        assertEquals(43, a.token().length(), "256 de biți în Base64 URL fără padding");
        assertTrue(a.token().matches("[A-Za-z0-9_-]+"));
    }

    @Test
    void invalidateEndsOnlyThatSessionAndIsHarmlessWhenRepeated() {
        Session a = sessions.create(user(1, "ana", Role.VIEWER));
        Session b = sessions.create(user(2, "bogdan", Role.ADMIN));

        sessions.invalidate(a.token());
        sessions.invalidate(a.token());
        sessions.invalidate(null);
        sessions.invalidate("necunoscut");

        assertFalse(sessions.isValid(a.token()));
        assertTrue(sessions.find(a.token()).isEmpty());
        assertTrue(sessions.isValid(b.token()));
    }

    @Test
    void unknownOrMissingTokensAreNotValid() {
        assertFalse(sessions.isValid(null));
        assertFalse(sessions.isValid(""));
        assertFalse(sessions.isValid("ghicit"));
        assertTrue(sessions.find(null).isEmpty());
    }

    @Test
    void invalidateUserEndsEverySessionOfThatUserOnly() {
        User ana = user(1, "ana", Role.OPERATOR);
        Session a1 = sessions.create(ana);
        Session a2 = sessions.create(ana);
        Session other = sessions.create(user(2, "bogdan", Role.OPERATOR));

        int removed = sessions.invalidateUser(1);

        assertEquals(2, removed);
        assertFalse(sessions.isValid(a1.token()));
        assertFalse(sessions.isValid(a2.token()));
        assertTrue(sessions.isValid(other.token()));
        assertEquals(0, sessions.invalidateUser(1));
    }

    @Test
    void manyThreadsCreatingSessionsGetUniqueTokens() throws Exception {
        int threads = 8;
        int each = 200;
        Set<String> tokens = ConcurrentHashMap.newKeySet();
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch done = new CountDownLatch(threads);
        for (int t = 0; t < threads; t++) {
            pool.execute(() -> {
                for (int i = 0; i < each; i++) {
                    tokens.add(sessions.create(user(1, "ana", Role.VIEWER)).token());
                }
                done.countDown();
            });
        }
        assertTrue(done.await(20, TimeUnit.SECONDS));
        pool.shutdown();

        assertEquals(threads * each, tokens.size());
        assertEquals(threads * each, sessions.activeCount());
    }
}