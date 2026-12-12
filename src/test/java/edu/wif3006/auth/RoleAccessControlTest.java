package edu.wif3006.auth;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Test;

import static edu.wif3006.auth.AuthRefused.Reason.*;
import static org.junit.jupiter.api.Assertions.*;

class RoleAccessControlTest {
    private static final Clock FIXED = Clock.fixed(Instant.parse("2026-12-12T10:00:00Z"), ZoneOffset.UTC);

    @Test
    void enforcesRoleHierarchyAndPermissions() {
        var hub = new AuthWorkspaceHub(FIXED);
        hub.register("amy", "amy", "amy@collab.local", "Amy Tan", "secret123");
        hub.register("ben", "ben", "ben@collab.local", "Ben Lee", "secret123");
        hub.register("cam", "cam", "cam@collab.local", "Cam Patel", "secret123");
        hub.register("dan", "dan", "dan@collab.local", "Dan Ong", "secret123");

        hub.createWorkspace("amy", "ws-1", "Alpha");
        hub.addMember("amy", "ws-1", "ben", Role.ADMIN);
        hub.addMember("amy", "ws-1", "cam", Role.MEMBER);
        hub.addMember("amy", "ws-1", "dan", Role.GUEST);

        assertEquals(Role.OWNER, hub.authorize("amy", "ws-1", Permission.MANAGE_WORKSPACE));
        assertEquals(Role.ADMIN, hub.authorize("ben", "ws-1", Permission.MANAGE_MEMBERS));
        assertEquals(Role.MEMBER, hub.authorize("cam", "ws-1", Permission.EDIT_CONTENT));
        assertEquals(Role.GUEST, hub.authorize("dan", "ws-1", Permission.VIEW_CONTENT));

        assertEquals(FORBIDDEN, assertThrows(AuthRefused.class,
                () -> hub.authorize("ben", "ws-1", Permission.MANAGE_WORKSPACE)).reason());
        assertEquals(FORBIDDEN, assertThrows(AuthRefused.class,
                () -> hub.authorize("cam", "ws-1", Permission.MANAGE_INVITES)).reason());
        assertEquals(FORBIDDEN, assertThrows(AuthRefused.class,
                () -> hub.authorize("dan", "ws-1", Permission.EDIT_CONTENT)).reason());
    }

    @Test
    void guardsRolePromotionDemotionAndSoleOwner() {
        var hub = new AuthWorkspaceHub(FIXED);
        hub.register("amy", "amy", "amy@collab.local", "Amy Tan", "secret123");
        hub.register("ben", "ben", "ben@collab.local", "Ben Lee", "secret123");
        hub.register("cam", "cam", "cam@collab.local", "Cam Patel", "secret123");

        hub.createWorkspace("amy", "ws-1", "Alpha");
        hub.addMember("amy", "ws-1", "ben", Role.ADMIN);
        hub.addMember("amy", "ws-1", "cam", Role.MEMBER);

        // ADMIN can switch MEMBER <-> GUEST, but cannot promote to ADMIN/OWNER or demote OWNER
        hub.changeRole("ben", "ws-1", "cam", Role.GUEST);
        assertEquals(Role.GUEST, hub.getWorkspace("amy", "ws-1").membershipOf("cam").orElseThrow().role());

        assertEquals(FORBIDDEN, assertThrows(AuthRefused.class,
                () -> hub.changeRole("ben", "ws-1", "cam", Role.ADMIN)).reason());
        assertEquals(FORBIDDEN, assertThrows(AuthRefused.class,
                () -> hub.changeRole("ben", "ws-1", "amy", Role.MEMBER)).reason());

        // Sole OWNER cannot demote self, until another OWNER is promoted
        assertEquals(LAST_OWNER_PROTECTED, assertThrows(AuthRefused.class,
                () -> hub.changeRole("amy", "ws-1", "amy", Role.ADMIN)).reason());

        hub.changeRole("amy", "ws-1", "ben", Role.OWNER);
        hub.changeRole("amy", "ws-1", "amy", Role.ADMIN);
        assertEquals(Role.OWNER, hub.getWorkspace("amy", "ws-1").membershipOf("ben").orElseThrow().role());
        assertEquals(Role.ADMIN, hub.getWorkspace("amy", "ws-1").membershipOf("amy").orElseThrow().role());
    }
}
