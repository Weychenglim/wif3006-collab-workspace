package edu.wif3006.docs.osgi.demo;

import edu.wif3006.docs.DocumentHub;
import edu.wif3006.docs.DocumentRefused;
import edu.wif3006.docs.SharedDocument;
import edu.wif3006.docs.osgi.DocumentHubService;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Set;

import static edu.wif3006.docs.DocumentRefused.Reason.*;
import static edu.wif3006.docs.SharedDocument.Access.EDIT;
import static edu.wif3006.docs.SharedDocument.Access.VIEW;
import static edu.wif3006.docs.SharedDocument.Status.*;

// walks through UC-4.1 to UC-4.5 and prints each step
record DocsScenario(String approver) {
    String run(DocumentHubService service) {
        String peer = approver.equals("amy") ? "cam" : "amy";
        DocumentHub hub = service.createHub(Set.of("amy", "ben", "cam"), Set.of(approver));
        List<String> out = new ArrayList<>();
        out.add("Shared Document Hub OSGi demo");
        out.add("Approver: " + approver + ", collaborator: " + peer + ", owner: ben");

        // UC-4.1
        SharedDocument doc = hub.create("ben", "spec", "Project spec", "Scope: document hub");
        expect(DRAFT, doc.status(), "new document is a draft");
        doc.edit("ben", 1, "Project spec", "Scope: document hub\nTimeline: week 14");
        out.add("UC-4.1 ben created 'Project spec' and saved version " + doc.revision());
        out.add("UC-4.1 stale save refused: " + refused(DOCUMENT_CHANGED, () -> doc.edit("ben", 1, "Old", "")));
        out.add("UC-4.1 " + peer + " opening without access refused: " + refused(NO_ACCESS, () -> hub.open(peer, "spec")));

        // UC-4.3
        doc.share("ben", peer, VIEW);
        expect("Project spec", hub.open(peer, "spec").title(), "viewer can open");
        out.add("UC-4.3 ben shared with " + peer + " (VIEW); edit refused: "
                + refused(NO_EDIT_ACCESS, () -> doc.edit(peer, 2, "Mine", "")));
        out.add("UC-4.3 " + peer + " sharing refused: " + refused(NOT_OWNER, () -> doc.share(peer, approver, VIEW)));
        doc.share("ben", peer, EDIT);
        out.add("UC-4.3 ben changed " + peer + " to EDIT; access list " + doc.permissions());

        // UC-4.2
        doc.edit(peer, 2, "Project spec", "Rewritten by " + peer);
        doc.restore("ben", 2);
        expect("Scope: document hub\nTimeline: week 14", doc.content(), "restore copies old content");
        out.add("UC-4.2 " + doc.versions().size() + " versions; ben restored version 2 as version " + doc.revision());
        out.add("UC-4.2 restoring current version refused: " + refused(ALREADY_CURRENT, () -> doc.restore("ben", 4)));

        // UC-4.4
        var comment = doc.addComment(peer, "Please add the demo date.");
        out.add("UC-4.4 " + peer + " commented on version " + comment.versionNumber()
                + "; ben editing it refused: " + refused(NOT_COMMENT_AUTHOR, () -> doc.editComment("ben", comment.id(), "x")));
        doc.resolveComment("ben", comment.id(), true);
        expect(true, doc.comments().get(0).resolved(), "owner resolves comment");
        out.add("UC-4.4 ben resolved the comment");

        // UC-4.5
        out.add("UC-4.5 approving a draft refused: " + refused(INVALID_TRANSITION, () -> doc.approve(approver)));
        doc.submit("ben");
        out.add("UC-4.5 ben submitted: " + doc.status() + "; editing refused: "
                + refused(DOCUMENT_LOCKED, () -> doc.edit("ben", 4, "Late", "")));
        expect("Project spec", hub.open(approver, "spec").title(), "approver can view while in review");
        out.add("UC-4.5 " + peer + " approving refused: " + refused(NOT_APPROVER, () -> doc.approve(peer)));
        doc.reject(approver, "Add the demo date.");
        out.add("UC-4.5 " + approver + " rejected with reason: " + doc.status() + "; " + approver
                + " access after review: " + refused(NO_ACCESS, () -> hub.open(approver, "spec")));
        doc.submit(peer);
        doc.approve(approver);
        expect(APPROVED, doc.status(), "approve");
        out.add("UC-4.5 " + peer + " resubmitted, " + approver + " approved: " + doc.status());
        doc.reopen("ben");
        out.add("UC-4.5 ben reopened: " + doc.status() + "; workflow events " + doc.workflow().size());
        SharedDocument own = hub.create(approver, "own", "Own notes", "");
        own.submit(approver);
        out.add("UC-4.5 approving own submission refused: " + refused(SELF_APPROVAL, () -> own.approve(approver)));

        // UC-4.1 delete
        out.add("UC-4.1 " + peer + " deleting refused: " + refused(NOT_OWNER, () -> hub.delete(peer, "spec")));
        hub.delete("ben", "spec");
        expect(0, hub.visibleTo("ben").size(), "delete document");
        out.add("UC-4.1 ben deleted the document");
        out.add("All five use cases passed");
        return String.join(System.lineSeparator(), out);
    }

    private static String refused(DocumentRefused.Reason expected, Runnable action) {
        try {
            action.run();
        } catch (DocumentRefused refused) {
            expect(expected, refused.reason(), "refusal");
            return refused.reason().name();
        }
        throw new IllegalStateException("Expected " + expected + " but the action succeeded");
    }

    private static void expect(Object expected, Object actual, String action) {
        if (!Objects.equals(expected, actual)) {
            throw new IllegalStateException(action + " expected " + expected + " but was " + actual);
        }
    }
}
