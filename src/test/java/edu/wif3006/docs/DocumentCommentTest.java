package edu.wif3006.docs;

import static edu.wif3006.docs.DocumentManagementTest.NOW;
import static edu.wif3006.docs.DocumentManagementTest.assertRefused;
import static edu.wif3006.docs.DocumentRefused.Reason.*;
import static edu.wif3006.docs.SharedDocument.Access.*;
import static org.junit.jupiter.api.Assertions.*;

import java.time.Clock;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

// UC-4.4 document comments
class DocumentCommentTest {
    private final DocumentHub hub = new DocumentHub(Set.of("amy", "ben", "cam"), Set.of("amy"),
            Clock.fixed(NOW, ZoneOffset.UTC));
    private final SharedDocument doc = hub.create("ben", "spec", "Spec", "one");

    @Test
    void viewerCommentsAgainstCurrentVersion() {
        doc.edit("ben", 1, "Spec", "two");
        doc.share("ben", "cam", VIEW);

        SharedDocument.Comment comment = doc.addComment("cam", "  Looks good ");

        assertEquals(new SharedDocument.Comment(1, "cam", "Looks good", 2, NOW, false), comment);
    }

    @Test
    void commentsAreListedOldestFirst() {
        doc.addComment("ben", "first");
        doc.addComment("ben", "second");

        assertEquals(List.of("first", "second"), doc.comments().stream().map(SharedDocument.Comment::text).toList());
    }

    @Test
    void emptyOrTooLongCommentIsRejected() {
        assertThrows(IllegalArgumentException.class, () -> doc.addComment("ben", " "));
        assertThrows(IllegalArgumentException.class, () -> doc.addComment("ben", "x".repeat(1001)));
        assertDoesNotThrow(() -> doc.addComment("ben", "x".repeat(1000)));
    }

    @Test
    void memberWithoutAccessCannotPostOrRead() {
        assertRefused(NO_ACCESS, () -> doc.addComment("cam", "Hello"));
        assertRefused(NO_ACCESS, () -> hub.open("cam", "spec"));
    }

    @Test
    void authorEditsAndDeletesOwnComment() {
        int id = doc.addComment("ben", "Typo").id();

        doc.editComment("ben", id, "Fixed typo");
        assertEquals("Fixed typo", doc.comments().get(0).text());

        doc.deleteComment("ben", id);
        assertTrue(doc.comments().isEmpty());
    }

    @Test
    void changingSomeoneElsesCommentIsRefused() {
        doc.share("ben", "cam", EDIT);
        int id = doc.addComment("cam", "Mine").id();

        assertRefused(NOT_COMMENT_AUTHOR, () -> doc.editComment("ben", id, "Changed"));
        assertRefused(NOT_COMMENT_AUTHOR, () -> doc.deleteComment("ben", id));
        assertRefused(NOT_FOUND, () -> doc.editComment("cam", 99, "Missing"));
    }

    @Test
    void ownerResolvesAndReopensComment() {
        doc.share("ben", "cam", VIEW);
        int id = doc.addComment("cam", "Add a diagram").id();

        assertRefused(NOT_OWNER, () -> doc.resolveComment("cam", id, true));
        doc.resolveComment("ben", id, true);
        assertTrue(doc.comments().get(0).resolved());
        doc.resolveComment("ben", id, false);
        assertFalse(doc.comments().get(0).resolved());
    }

    @Test
    void commentsAreAllowedInEveryStatus() {
        doc.submit("ben");
        doc.addComment("amy", "Reviewing");
        doc.approve("amy");
        doc.addComment("ben", "Thanks");

        assertEquals(2, doc.comments().size());
    }
}
