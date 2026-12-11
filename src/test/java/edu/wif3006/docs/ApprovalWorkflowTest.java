package edu.wif3006.docs;

import static edu.wif3006.docs.DocumentManagementTest.NOW;
import static edu.wif3006.docs.DocumentManagementTest.assertRefused;
import static edu.wif3006.docs.DocumentRefused.Reason.*;
import static edu.wif3006.docs.SharedDocument.Access.*;
import static edu.wif3006.docs.SharedDocument.Action.*;
import static edu.wif3006.docs.SharedDocument.Status.*;
import static org.junit.jupiter.api.Assertions.*;

import java.time.Clock;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

// UC-4.5 draft to approved workflow
class ApprovalWorkflowTest {
    private final DocumentHub hub = new DocumentHub(Set.of("amy", "ben", "cam"), Set.of("amy", "cam"),
            Clock.fixed(NOW, ZoneOffset.UTC));
    private final SharedDocument doc = hub.create("ben", "spec", "Spec", "");

    @Test
    void ownerSubmitsAndApproverApproves() {
        doc.submit("ben");
        assertEquals(IN_REVIEW, doc.status());
        assertEquals("ben", doc.submittedBy());

        doc.approve("amy");
        assertEquals(APPROVED, doc.status());
        assertEquals("amy", doc.approvedBy());
        assertEquals(NOW, doc.approvedAt());
    }

    @Test
    void editCollaboratorCanSubmitButViewerCannot() {
        doc.share("ben", "amy", VIEW);
        doc.share("ben", "cam", EDIT);

        assertRefused(NO_EDIT_ACCESS, () -> doc.submit("amy"));
        doc.submit("cam");
        assertEquals("cam", doc.submittedBy());
    }

    @Test
    void approverRejectsWithReasonBackToDraft() {
        doc.submit("ben");

        assertThrows(IllegalArgumentException.class, () -> doc.reject("amy", " "));
        doc.reject("amy", "Add references");

        assertEquals(DRAFT, doc.status());
        assertEquals(new SharedDocument.WorkflowEvent(IN_REVIEW, DRAFT, "amy", NOW, "Add references"),
                doc.workflow().get(1));
        doc.edit("ben", 1, "Spec", "with references");
    }

    @Test
    void ownerReopensApprovedDocumentAndApprovalIsCleared() {
        doc.submit("ben");
        doc.approve("amy");

        assertRefused(NOT_OWNER, () -> doc.reopen("amy"));
        doc.reopen("ben");

        assertEquals(DRAFT, doc.status());
        assertNull(doc.approvedBy());
        assertNull(doc.approvedAt());
    }

    @Test
    void approverCannotReviewOwnSubmission() {
        SharedDocument own = hub.create("amy", "own", "Own", "");
        own.submit("amy");

        assertRefused(SELF_APPROVAL, () -> own.approve("amy"));
        assertRefused(SELF_APPROVAL, () -> own.reject("amy", "No"));
        own.approve("cam");
        assertEquals(APPROVED, own.status());
    }

    @Test
    void nonApproverCannotApproveOrReject() {
        doc.share("ben", "amy", EDIT);
        doc.submit("amy");

        assertRefused(NOT_APPROVER, () -> doc.approve("ben"));
        assertRefused(NOT_APPROVER, () -> doc.reject("ben", "No"));
    }

    @Test
    void invalidTransitionsAreRefused() {
        assertRefused(INVALID_TRANSITION, () -> doc.approve("amy"));
        assertRefused(INVALID_TRANSITION, () -> doc.reject("amy", "No"));
        assertRefused(INVALID_TRANSITION, () -> doc.reopen("ben"));

        doc.submit("ben");
        assertRefused(INVALID_TRANSITION, () -> doc.submit("ben"));
        doc.approve("amy");
        assertRefused(INVALID_TRANSITION, () -> doc.submit("ben"));
    }

    @Test
    void workflowHistoryRecordsEveryTransition() {
        doc.submit("ben");
        doc.reject("amy", "Too short");
        doc.submit("ben");
        doc.approve("cam");
        doc.reopen("ben");

        assertEquals(List.of(IN_REVIEW, DRAFT, IN_REVIEW, APPROVED, DRAFT),
                doc.workflow().stream().map(SharedDocument.WorkflowEvent::to).toList());
    }

    @Test
    void approverGetsViewAndCommentAccessOnlyWhileInReview() {
        assertRefused(NO_ACCESS, () -> hub.open("amy", "spec"));

        doc.submit("ben");
        assertEquals("Spec", hub.open("amy", "spec").title());
        assertEquals(List.of("spec"), hub.visibleTo("amy").stream().map(SharedDocument::id).toList());
        doc.addComment("amy", "Please add a summary");

        doc.reject("amy", "Add a summary");
        assertRefused(NO_ACCESS, () -> hub.open("amy", "spec"));
        assertEquals(1, doc.comments().size());
    }

    @Test
    void approverNeverGetsEditAccessFromReview() {
        doc.submit("ben");

        assertFalse(doc.canEdit("amy"));
        doc.reject("amy", "Fix it");
        assertRefused(NO_EDIT_ACCESS, () -> doc.edit("amy", 1, "Spec", "changed"));
    }

    @Test
    void approverSharedOnDocumentKeepsAccessAfterReview() {
        doc.share("ben", "amy", VIEW);
        doc.submit("ben");
        doc.approve("amy");

        assertEquals(APPROVED, hub.open("amy", "spec").status());
    }

    @Test
    void nextActionsShowOnlyValidStepsForMember() {
        doc.share("ben", "cam", VIEW);
        assertEquals(Set.of(SUBMIT), doc.nextActions("ben"));
        assertEquals(Set.of(), doc.nextActions("cam"));

        doc.submit("ben");
        assertEquals(Set.of(APPROVE, REJECT), doc.nextActions("amy"));
        assertEquals(Set.of(), doc.nextActions("ben"));

        doc.approve("amy");
        assertEquals(Set.of(REOPEN), doc.nextActions("ben"));
        assertEquals(Set.of(), doc.nextActions("amy"));
    }
}
