package edu.wif3006.docs;

import static edu.wif3006.docs.DocumentManagementTest.assertRefused;
import static edu.wif3006.docs.DocumentRefused.Reason.*;
import static edu.wif3006.docs.SharedDocument.Access.*;
import static org.junit.jupiter.api.Assertions.*;

import java.time.Clock;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

// UC-4.3 share permissions
class SharePermissionTest {
    private final DocumentHub hub = new DocumentHub(Set.of("amy", "ben", "cam"), Set.of("amy"),
            Clock.fixed(DocumentManagementTest.NOW, ZoneOffset.UTC));
    private final SharedDocument doc = hub.create("ben", "spec", "Spec", "");

    @Test
    void ownerGrantsViewOrEditAccess() {
        doc.share("ben", "amy", VIEW);
        doc.share("ben", "cam", EDIT);

        assertEquals(Map.of("amy", VIEW, "cam", EDIT), doc.permissions());
        assertTrue(doc.canView("amy"));
        assertFalse(doc.canEdit("amy"));
        assertTrue(doc.canEdit("cam"));
    }

    @Test
    void ownerChangesLevelAndRevokesAccess() {
        doc.share("ben", "cam", VIEW);
        doc.share("ben", "cam", EDIT);
        assertTrue(doc.canEdit("cam"));

        doc.revoke("ben", "cam");
        assertFalse(doc.canView("cam"));
        assertRefused(NO_ACCESS, () -> hub.open("cam", "spec"));
    }

    @Test
    void anyoneWithAccessSeesWhoHasAccess() {
        doc.share("ben", "cam", VIEW);

        assertEquals(Map.of("cam", VIEW), hub.open("cam", "spec").permissions());
    }

    @Test
    void sharingWithNonMemberIsRefused() {
        assertRefused(NOT_MEMBER, () -> doc.share("ben", "zoe", VIEW));
    }

    @Test
    void ownerCannotChangeOrRevokeOwnAccess() {
        assertThrows(IllegalArgumentException.class, () -> doc.share("ben", "ben", VIEW));
        assertThrows(IllegalArgumentException.class, () -> doc.revoke("ben", "ben"));
        assertTrue(doc.canEdit("ben"));
    }

    @Test
    void nonOwnerCannotChangePermissions() {
        doc.share("ben", "cam", EDIT);

        assertRefused(NOT_OWNER, () -> doc.share("cam", "amy", EDIT));
        assertRefused(NOT_OWNER, () -> doc.revoke("cam", "cam"));
        assertEquals(Map.of("cam", EDIT), doc.permissions());
    }
}
