package edu.wif3006.auth;

import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.Test;

import static edu.wif3006.auth.AuthRefused.Reason.FORBIDDEN;
import static org.junit.jupiter.api.Assertions.*;

class ActivityLogTest {

    @Test
    void recordsAndFiltersActivityAndEnforcesViewPermission() {
        var t0 = Instant.parse("2026-12-12T10:00:00Z");
        var clock = new MutableClock(t0);
        var hub = new AuthWorkspaceHub(clock);
        hub.register("amy", "amy", "amy@collab.local", "Amy Tan", "secret123");
        hub.register("ben", "ben", "ben@collab.local", "Ben Lee", "secret123");
        hub.createWorkspace("amy", "ws-1", "Alpha");

        clock.advance(Duration.ofMinutes(5));
        var invite = hub.createInvite("amy", "ws-1", Role.MEMBER, 2, Duration.ofHours(1));

        clock.advance(Duration.ofMinutes(5));
        hub.joinByInvite("ben", invite.code());

        clock.advance(Duration.ofMinutes(5));
        hub.changeRole("amy", "ws-1", "ben", Role.ADMIN);

        var all = hub.activityLog("amy", "ws-1", null, null, null, null);
        assertEquals(4, all.size());
        assertEquals("ROLE_CHANGED", all.get(0).actionType());
        assertEquals("WORKSPACE_CREATED", all.get(3).actionType());

        var benEvents = hub.activityLog("ben", "ws-1", "ben", null, null, null);
        assertEquals(1, benEvents.size());
        assertEquals("MEMBER_JOINED_VIA_INVITE", benEvents.get(0).actionType());

        var window = hub.activityLog("amy", "ws-1", null, null,
                t0.plus(Duration.ofMinutes(4)), t0.plus(Duration.ofMinutes(11)));
        assertEquals(2, window.size());

        hub.changeRole("amy", "ws-1", "ben", Role.MEMBER);
        assertEquals(FORBIDDEN, assertThrows(AuthRefused.class,
                () -> hub.activityLog("ben", "ws-1", null, null, null, null)).reason());
    }
}
