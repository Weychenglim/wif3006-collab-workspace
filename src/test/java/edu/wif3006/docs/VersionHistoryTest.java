package edu.wif3006.docs;

import static edu.wif3006.docs.DocumentManagementTest.assertRefused;
import static edu.wif3006.docs.DocumentRefused.Reason.*;
import static edu.wif3006.docs.SharedDocument.Access.*;
import static org.junit.jupiter.api.Assertions.*;

import java.time.Clock;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

// UC-4.2 version history and restore
class VersionHistoryTest {
    private final DocumentHub hub = new DocumentHub(Set.of("amy", "ben", "cam"), Set.of("amy"),
            Clock.fixed(DocumentManagementTest.NOW, ZoneOffset.UTC));
    private final SharedDocument doc = hub.create("ben", "spec", "Draft", "one");

    @Test
    void versionsAreListedNewestFirst() {
        doc.edit("ben", 1, "Draft", "two");
        doc.edit("ben", 2, "Final", "three");

        assertEquals(List.of(3, 2, 1), doc.versions().stream().map(SharedDocument.Version::number).toList());
        assertEquals("two", doc.version(2).content());
    }

    @Test
    void restoreAddsNewVersionCopyingOldOneAndKeepsHistory() {
        doc.edit("ben", 1, "Final", "two");

        doc.restore("ben", 1);

        assertEquals(3, doc.revision());
        assertEquals("Draft", doc.title());
        assertEquals("one", doc.content());
        assertEquals("two", doc.version(2).content());
    }

    @Test
    void editCollaboratorCanRestoreButViewerCannot() {
        doc.edit("ben", 1, "Draft", "two");
        doc.share("ben", "amy", EDIT);
        doc.share("ben", "cam", VIEW);

        assertRefused(NO_EDIT_ACCESS, () -> doc.restore("cam", 1));
        doc.restore("amy", 1);
        assertEquals("amy", doc.version(3).authorId());
    }

    @Test
    void restoringCurrentVersionIsRefused() {
        assertRefused(ALREADY_CURRENT, () -> doc.restore("ben", 1));
    }

    @Test
    void restoringUnknownVersionIsRefused() {
        assertRefused(NOT_FOUND, () -> doc.restore("ben", 9));
        assertRefused(NOT_FOUND, () -> doc.version(0));
    }

    @Test
    void restoringWhileInReviewOrApprovedIsRefused() {
        doc.edit("ben", 1, "Draft", "two");
        doc.submit("ben");
        assertRefused(DOCUMENT_LOCKED, () -> doc.restore("ben", 1));

        doc.approve("amy");
        assertRefused(DOCUMENT_LOCKED, () -> doc.restore("ben", 1));
        assertEquals(2, doc.revision());
    }
}
