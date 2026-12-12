package edu.wif3006.auth;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Test;

import static edu.wif3006.auth.AuthRefused.Reason.*;
import static org.junit.jupiter.api.Assertions.*;

class InviteCodeWorkflowTest {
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
    void createsRedeemsAndExhaustsInviteCodes() {
        var clock = new MutableClock(Instant.parse("2026-12-12T10:00:00Z"));
        var hub = new AuthWorkspaceHub(clock);
        hub.register("amy", "amy", "amy@collab.local", "Amy Tan", "secret123");
        hub.register("ben", "ben", "ben@collab.local", "Ben Lee", "secret123");
        hub.register("cam", "cam", "cam@collab.local", "Cam Patel", "secret123");
        hub.createWorkspace("amy", "ws-1", "Alpha");

        assertEquals(INVALID_INPUT, assertThrows(AuthRefused.class,
                () -> hub.createInvite("amy", "ws-1", Role.ADMIN, 2, Duration.ofHours(1))).reason());

        var invite = hub.createInvite("amy", "ws-1", Role.MEMBER, 1, Duration.ofHours(1));
        assertTrue(invite.code().startsWith("JOIN-"));

        var joined = hub.joinByInvite("ben", invite.code().toLowerCase());
        assertEquals(Role.MEMBER, joined.membershipOf("ben").orElseThrow().role());

        assertEquals(ALREADY_MEMBER, assertThrows(AuthRefused.class,
                () -> hub.joinByInvite("ben", invite.code())).reason());
        assertEquals(INVITE_EXHAUSTED, assertThrows(AuthRefused.class,
                () -> hub.joinByInvite("cam", invite.code())).reason());
        assertEquals(FORBIDDEN, assertThrows(AuthRefused.class,
                () -> hub.listInvites("ben", "ws-1")).reason());
    }

    @Test
    void rejectsRevokedAndExpiredInvites() {
        var clock = new MutableClock(Instant.parse("2026-12-12T10:00:00Z"));
        var hub = new AuthWorkspaceHub(clock);
        hub.register("amy", "amy", "amy@collab.local", "Amy Tan", "secret123");
        hub.register("ben", "ben", "ben@collab.local", "Ben Lee", "secret123");
        hub.createWorkspace("amy", "ws-1", "Alpha");

        var revokedInvite = hub.createInvite("amy", "ws-1", Role.GUEST, 5, Duration.ofHours(2));
        hub.revokeInvite("amy", "ws-1", revokedInvite.code());
        assertEquals(INVITE_REVOKED, assertThrows(AuthRefused.class,
                () -> hub.joinByInvite("ben", revokedInvite.code())).reason());

        var expiringInvite = hub.createInvite("amy", "ws-1", Role.MEMBER, 5, Duration.ofMinutes(15));
        clock.advance(Duration.ofMinutes(16));
        assertEquals(INVITE_EXPIRED, assertThrows(AuthRefused.class,
                () -> hub.joinByInvite("ben", expiringInvite.code())).reason());
        assertEquals(INVITE_NOT_FOUND, assertThrows(AuthRefused.class,
                () -> hub.joinByInvite("ben", "JOIN-NOPE-0000")).reason());
    }
}
