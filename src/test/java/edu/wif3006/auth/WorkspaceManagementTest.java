package edu.wif3006.auth;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Test;

import static edu.wif3006.auth.AuthRefused.Reason.*;
import static org.junit.jupiter.api.Assertions.*;

class WorkspaceManagementTest {
    private static final Clock FIXED = Clock.fixed(Instant.parse("2026-12-12T10:00:00Z"), ZoneOffset.UTC);

    @Test
    void createsRenamesSwitchesAndArchivesWorkspacesAndMembers() {
        var hub = new AuthWorkspaceHub(FIXED);
        hub.register("amy", "amy", "amy@collab.local", "Amy Tan", "secret123");
        hub.register("ben", "ben", "ben@collab.local", "Ben Lee", "secret123");

        var ws1 = hub.createWorkspace("amy", "ws-1", "Alpha");
        var ws2 = hub.createWorkspace("amy", "ws-2", "Beta");
        assertEquals(Role.OWNER, ws1.membershipOf("amy").orElseThrow().role());
        assertEquals(2, hub.listWorkspacesForUser("amy").size());

        var session = hub.login("amy", "secret123");
        assertEquals("ws-1", session.activeWorkspaceId());
        var switched = hub.switchWorkspace(session.token(), "ws-2");
        assertEquals("ws-2", switched.activeWorkspaceId());

        var renamed = hub.renameWorkspace("amy", "ws-1", "Alpha Core");
        assertEquals("Alpha Core", renamed.name());

        hub.addMember("amy", "ws-1", "ben", Role.MEMBER);
        assertEquals(2, hub.getWorkspace("ben", "ws-1").members().size());

        hub.removeMember("ben", "ws-1", "ben");
        assertEquals(1, hub.getWorkspace("amy", "ws-1").members().size());

        var archived = hub.archiveWorkspace("amy", "ws-1");
        assertTrue(archived.archived());
        assertEquals(WORKSPACE_ARCHIVED, assertThrows(AuthRefused.class,
                () -> hub.renameWorkspace("amy", "ws-1", "Closed")).reason());
    }

    @Test
    void protectsLastOwnerAndRejectsDuplicateOrNonMemberActions() {
        var hub = new AuthWorkspaceHub(FIXED);
        hub.register("amy", "amy", "amy@collab.local", "Amy Tan", "secret123");
        hub.register("ben", "ben", "ben@collab.local", "Ben Lee", "secret123");
        hub.createWorkspace("amy", "ws-1", "Alpha");

        assertEquals(LAST_OWNER_PROTECTED, assertThrows(AuthRefused.class,
                () -> hub.removeMember("amy", "ws-1", "amy")).reason());

        hub.addMember("amy", "ws-1", "ben", Role.OWNER);
        assertEquals(ALREADY_MEMBER, assertThrows(AuthRefused.class,
                () -> hub.addMember("amy", "ws-1", "ben", Role.MEMBER)).reason());

        hub.removeMember("amy", "ws-1", "ben");
        assertEquals(NOT_MEMBER, assertThrows(AuthRefused.class,
                () -> hub.getWorkspace("ben", "ws-1")).reason());
    }

    @Test
    void rejectsOversizedWorkspaceIdAndName() {
        var hub = new AuthWorkspaceHub(FIXED);
        hub.register("amy", "amy", "amy@collab.local", "Amy Tan", "secret123");
        hub.createWorkspace("amy", "ws-1", "Alpha");

        assertEquals(INVALID_INPUT, assertThrows(AuthRefused.class,
                () -> hub.createWorkspace("amy", "w".repeat(129), "Valid Name")).reason());
        assertEquals(INVALID_INPUT, assertThrows(AuthRefused.class,
                () -> hub.createWorkspace("amy", "ws-long", "n".repeat(121))).reason());
        assertEquals(INVALID_INPUT, assertThrows(AuthRefused.class,
                () -> hub.renameWorkspace("amy", "ws-1", "n".repeat(121))).reason());
    }
}
