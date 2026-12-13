package edu.wif3006.auth;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Test;

import static edu.wif3006.auth.AuthRefused.Reason.*;
import static org.junit.jupiter.api.Assertions.*;

class AuthenticationTest {
    private static final class MutableClock extends Clock {
        private Instant instant;

        MutableClock(Instant initial) {
            this.instant = initial;
        }

        void advance(Duration delta) {
            instant = instant.plus(delta);
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return instant;
        }
    }

    @Test
    void registersHashesPasswordAndAuthenticatesByUsernameOrEmail() {
        var clock = new MutableClock(Instant.parse("2026-12-12T10:00:00Z"));
        var hub = new AuthWorkspaceHub(clock, Duration.ofHours(2));

        var amy = hub.register("amy", "Amy", "Amy@Collab.Local", "Amy Tan", "secret123");
        assertNotEquals("secret123", amy.passwordHash());
        assertTrue(PasswordHasher.verify("secret123", amy.passwordHash()));
        assertFalse(PasswordHasher.verify("wrongpass", amy.passwordHash()));

        var sessionByUsername = hub.login("AMY", "secret123");
        var sessionByEmail = hub.login("amy@collab.local", "secret123");
        assertEquals("amy", hub.authenticate(sessionByUsername.token()).userId());
        assertEquals("amy", hub.authenticate(sessionByEmail.token()).userId());
        assertNotEquals(sessionByUsername.token(), sessionByEmail.token());
    }

    @Test
    void rejectsInvalidInputDuplicatesAndWrongCredentials() {
        var hub = new AuthWorkspaceHub(Clock.fixed(Instant.parse("2026-12-12T10:00:00Z"), ZoneOffset.UTC));
        hub.register("amy", "amy", "amy@collab.local", "Amy Tan", "secret123");

        assertEquals(INVALID_INPUT, assertThrows(AuthRefused.class,
                () -> hub.register("ben", "ben", "not-an-email", "Ben", "secret123")).reason());
        assertEquals(INVALID_INPUT, assertThrows(AuthRefused.class,
                () -> hub.register("ben", "ben", "ben@collab.local", "Ben", "123")).reason());
        assertEquals(DUPLICATE_USER, assertThrows(AuthRefused.class,
                () -> hub.register("amy2", "AMY", "other@collab.local", "Amy 2", "secret123")).reason());
        assertEquals(DUPLICATE_USER, assertThrows(AuthRefused.class,
                () -> hub.register("amy2", "amy2", "AMY@collab.local", "Amy 2", "secret123")).reason());
        assertEquals(INVALID_CREDENTIALS, assertThrows(AuthRefused.class,
                () -> hub.login("amy", "wrong-password")).reason());
        assertEquals(INVALID_CREDENTIALS, assertThrows(AuthRefused.class,
                () -> hub.login("nobody", "secret123")).reason());
    }

    @Test
    void expiresSessionsByClockAndRevokesOnLogout() {
        var clock = new MutableClock(Instant.parse("2026-12-12T10:00:00Z"));
        var hub = new AuthWorkspaceHub(clock, Duration.ofMinutes(30));
        hub.register("amy", "amy", "amy@collab.local", "Amy Tan", "secret123");
        hub.createWorkspace("amy", "ws-1", "Team Alpha");

        var s1 = hub.login("amy", "secret123");
        assertEquals("ws-1", s1.activeWorkspaceId());

        hub.logout(s1.token());
        assertEquals(UNAUTHENTICATED, assertThrows(AuthRefused.class, () -> hub.authenticate(s1.token())).reason());

        var s2 = hub.login("amy", "secret123");
        clock.advance(Duration.ofMinutes(31));
        assertEquals(SESSION_EXPIRED, assertThrows(AuthRefused.class, () -> hub.authenticate(s2.token())).reason());
    }

    @Test
    void rejectsUsernamesThatCollideWithEmailOrBreakUrls() {
        var hub = new AuthWorkspaceHub(Clock.fixed(Instant.parse("2026-12-12T10:00:00Z"), ZoneOffset.UTC));
        hub.register("amy", "amy", "amy@collab.local", "Amy Tan", "secret123");

        assertEquals(INVALID_INPUT, assertThrows(AuthRefused.class,
                () -> hub.register("hijack", "amy@collab.local", "fake@collab.local", "Fake", "secret123")).reason());
        assertEquals(INVALID_INPUT, assertThrows(AuthRefused.class,
                () -> hub.register("bad-slash", "bad/user", "bad@collab.local", "Bad", "secret123")).reason());
        assertEquals(INVALID_INPUT, assertThrows(AuthRefused.class,
                () -> hub.register("too-long", "a".repeat(65), "long@collab.local", "Long", "secret123")).reason());

        assertEquals("amy", hub.login("amy@collab.local", "secret123").userId());
    }
}
