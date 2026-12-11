package edu.wif3006.docs;

import static edu.wif3006.docs.DocumentRefused.Reason.*;
import static edu.wif3006.docs.SharedDocument.Access.*;
import static org.junit.jupiter.api.Assertions.*;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;

// UC-4.1 manage shared documents
class DocumentManagementTest {
    static final Instant NOW = Instant.parse("2026-12-11T02:00:00Z");
    private final DocumentHub hub = new DocumentHub(Set.of("amy", "ben", "cam"), Set.of("amy"),
            Clock.fixed(NOW, ZoneOffset.UTC));

    @Test
    void creatorBecomesOwnerOfDraftWithFirstVersion() {
        SharedDocument doc = hub.create("ben", "spec", "  Project spec ", "Scope");

        assertEquals("ben", doc.ownerId());
        assertEquals(SharedDocument.Status.DRAFT, doc.status());
        assertEquals("Project spec", doc.title());
        assertEquals(1, doc.revision());
        assertEquals(new SharedDocument.Version(1, "ben", NOW, "Project spec", "Scope"), doc.version(1));
    }

    @Test
    void blankOrTooLongTitleIsRejected() {
        assertThrows(IllegalArgumentException.class, () -> hub.create("amy", "a", " ", "x"));
        assertThrows(IllegalArgumentException.class, () -> hub.create("amy", "b", "x".repeat(121), "x"));
        assertDoesNotThrow(() -> hub.create("amy", "c", "x".repeat(120), "x"));
    }

    @Test
    void duplicateIdAndNonMemberCreatorAreRejected() {
        hub.create("amy", "spec", "Spec", "");

        assertThrows(IllegalArgumentException.class, () -> hub.create("amy", "spec", "Again", ""));
        assertRefused(NOT_MEMBER, () -> hub.create("zoe", "other", "Other", ""));
    }

    @Test
    void listShowsOnlyDocumentsOwnedOrSharedWithMember() {
        hub.create("amy", "mine", "Mine", "");
        SharedDocument shared = hub.create("ben", "shared", "Shared", "");
        hub.create("ben", "private", "Private", "");
        shared.share("ben", "amy", VIEW);

        assertEquals(List.of("mine", "shared"),
                hub.visibleTo("amy").stream().map(SharedDocument::id).toList());
        assertEquals(0, hub.visibleTo("cam").size());
    }

    @Test
    void openingWithoutAccessOrUnknownIdIsRefused() {
        hub.create("ben", "spec", "Spec", "");

        assertRefused(NO_ACCESS, () -> hub.open("cam", "spec"));
        assertRefused(NOT_FOUND, () -> hub.open("cam", "missing"));
        assertEquals("Spec", hub.open("ben", "spec").title());
    }

    @Test
    void ownerAndEditCollaboratorSaveNewVersions() {
        SharedDocument doc = hub.create("amy", "spec", "Spec", "v1");
        doc.share("amy", "ben", EDIT);

        doc.edit("amy", 1, "Spec", "v2");
        doc.edit("ben", 2, "Spec final", "v3");

        assertEquals(3, doc.revision());
        assertEquals("Spec final", doc.title());
        assertEquals("v3", doc.content());
        assertEquals("ben", doc.version(3).authorId());
    }

    @Test
    void viewOnlyCollaboratorCannotEdit() {
        SharedDocument doc = hub.create("amy", "spec", "Spec", "");
        doc.share("amy", "ben", VIEW);

        assertRefused(NO_EDIT_ACCESS, () -> doc.edit("ben", 1, "Spec", "changed"));
        assertRefused(NO_EDIT_ACCESS, () -> doc.edit("cam", 1, "Spec", "changed"));
        assertEquals(1, doc.revision());
    }

    @Test
    void savingWithOutdatedRevisionIsRefused() {
        SharedDocument doc = hub.create("amy", "spec", "Spec", "");
        doc.edit("amy", 1, "Spec", "first");

        assertRefused(DOCUMENT_CHANGED, () -> doc.edit("amy", 1, "Spec", "stale"));
        assertEquals("first", doc.content());
    }

    @Test
    void editingOutsideDraftIsRefused() {
        SharedDocument doc = hub.create("ben", "spec", "Spec", "");
        doc.submit("ben");

        assertRefused(DOCUMENT_LOCKED, () -> doc.edit("ben", 1, "Spec", "late change"));
    }

    @Test
    void onlyOwnerCanDelete() {
        SharedDocument doc = hub.create("amy", "spec", "Spec", "");
        doc.share("amy", "ben", EDIT);

        assertRefused(NOT_OWNER, () -> hub.delete("ben", "spec"));
        hub.delete("amy", "spec");
        assertRefused(NOT_FOUND, () -> hub.open("amy", "spec"));
    }

    static void assertRefused(DocumentRefused.Reason reason, Executable action) {
        assertEquals(reason, assertThrows(DocumentRefused.class, action).reason());
    }
}
