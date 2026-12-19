package edu.wif3006.docs.web;

import edu.wif3006.docs.DocumentHub;
import edu.wif3006.docs.DocumentRefused;
import edu.wif3006.docs.SharedDocument;
import edu.wif3006.docs.SharedDocument.Access;
import edu.wif3006.docs.SharedDocument.Action;
import edu.wif3006.docs.SharedDocument.Comment;
import edu.wif3006.docs.SharedDocument.State;
import edu.wif3006.docs.SharedDocument.Status;
import edu.wif3006.docs.SharedDocument.Version;
import edu.wif3006.docs.SharedDocument.WorkflowEvent;
import edu.wif3006.docs.web.JdbcDocumentStore.DocKey;
import edu.wif3006.kanban.web.WorkspaceDirectory;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

// document hub REST API
@RestController
@RequestMapping("/api/docs")
class DocumentController {
    private final JdbcDocumentStore store;
    private final WorkspaceDirectory directory;
    private final ActingMember actingMember;
    private final Clock clock;

    DocumentController(JdbcDocumentStore store, WorkspaceDirectory directory, ActingMember actingMember,
                       Clock clock) {
        this.store = store;
        this.directory = directory;
        this.actingMember = actingMember;
        this.clock = clock;
    }

    record DocList(String actingId, List<WorkspaceDirectory.Member> members, Set<String> approverIds,
                   List<DocSummary> documents) {}
    record DocSummary(String id, String title, String ownerId, Status status, boolean awaitingReview) {}
    record VersionInfo(int number, String authorId, Instant savedAt, String title) {}
    record DocView(String id, String title, String content, String ownerId, Status status, int revision,
                   String submittedBy, String approvedBy, Instant approvedAt, boolean owner, boolean canEdit,
                   Set<Action> nextActions, Map<String, Access> permissions, List<VersionInfo> versions,
                   List<Comment> comments, List<WorkflowEvent> workflow) {}
    record NewDoc(String title, String content) {}
    record EditDoc(int baseRevision, String title, String content) {}
    record ShareLevel(Access access) {}
    record CommentText(String text) {}
    record Resolved(boolean resolved) {}
    record Reason(String reason) {}
    record Problem(String code, String message) {}

    // UC-4.1
    @GetMapping
    DocList list() {
        String actor = actor();
        DocumentHub hub = hub();
        store.list(workspaceId()).forEach(hub::restore);
        var docs = hub.visibleTo(actor).stream()
                .map(d -> new DocSummary(d.id(), d.title(), d.ownerId(), d.status(),
                        d.nextActions(actor).contains(Action.APPROVE)))
                .toList();
        var workspace = directory.currentWorkspace();
        return new DocList(actor, workspace.members(), DocumentConfig.approverIds(workspace), docs);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    DocView create(@RequestBody NewDoc input) {
        String actor = actor();
        requireNotGuest(actor);
        SharedDocument doc = hub().create(actor, UUID.randomUUID().toString(), input.title(), input.content());
        store.insert(workspaceId(), doc.state());
        return view(doc, actor);
    }

    @GetMapping("/{id}")
    DocView open(@PathVariable String id) {
        String actor = actor();
        return view(load(id, actor), actor);
    }

    @PutMapping("/{id}")
    DocView edit(@PathVariable String id, @RequestBody EditDoc input) {
        return change(id, (doc, actor) -> doc.edit(actor, input.baseRevision(), input.title(), input.content()));
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void delete(@PathVariable String id) {
        String actor = actor();
        requireNotGuest(actor);
        DocumentHub hub = hub();
        if (!store.delete(key(id), state -> {
            hub.restore(state);
            hub.delete(actor, id);
        })) {
            throw notFound();
        }
    }

    // UC-4.2
    @GetMapping("/{id}/versions/{number}")
    Version version(@PathVariable String id, @PathVariable int number) {
        return load(id, actor()).version(number);
    }

    @PostMapping("/{id}/versions/{number}/restore")
    DocView restore(@PathVariable String id, @PathVariable int number) {
        return change(id, (doc, actor) -> doc.restore(actor, number));
    }

    // UC-4.3
    @PutMapping("/{id}/permissions/{memberId}")
    DocView share(@PathVariable String id, @PathVariable String memberId, @RequestBody ShareLevel input) {
        return change(id, (doc, actor) -> doc.share(actor, memberId, input.access()));
    }

    @DeleteMapping("/{id}/permissions/{memberId}")
    DocView revoke(@PathVariable String id, @PathVariable String memberId) {
        return change(id, (doc, actor) -> doc.revoke(actor, memberId));
    }

    // UC-4.4
    @PostMapping("/{id}/comments")
    @ResponseStatus(HttpStatus.CREATED)
    DocView comment(@PathVariable String id, @RequestBody CommentText input) {
        return change(id, (doc, actor) -> doc.addComment(actor, input.text()));
    }

    @PutMapping("/{id}/comments/{commentId}")
    DocView editComment(@PathVariable String id, @PathVariable int commentId, @RequestBody CommentText input) {
        return change(id, (doc, actor) -> doc.editComment(actor, commentId, input.text()));
    }

    @DeleteMapping("/{id}/comments/{commentId}")
    DocView deleteComment(@PathVariable String id, @PathVariable int commentId) {
        return change(id, (doc, actor) -> doc.deleteComment(actor, commentId));
    }

    @PutMapping("/{id}/comments/{commentId}/resolved")
    DocView resolve(@PathVariable String id, @PathVariable int commentId, @RequestBody Resolved input) {
        return change(id, (doc, actor) -> doc.resolveComment(actor, commentId, input.resolved()));
    }

    // UC-4.5
    @PostMapping("/{id}/submit")
    DocView submit(@PathVariable String id) {
        return change(id, SharedDocument::submit);
    }

    @PostMapping("/{id}/approve")
    DocView approve(@PathVariable String id) {
        return change(id, SharedDocument::approve);
    }

    @PostMapping("/{id}/reject")
    DocView reject(@PathVariable String id, @RequestBody Reason input) {
        return change(id, (doc, actor) -> doc.reject(actor, input.reason()));
    }

    @PostMapping("/{id}/reopen")
    DocView reopen(@PathVariable String id) {
        return change(id, SharedDocument::reopen);
    }

    private interface DocAction {
        void apply(SharedDocument doc, String actor);
    }

    private DocView change(String id, DocAction action) {
        String actor = actor();
        requireNotGuest(actor);
        DocumentHub hub = hub();
        State after = store.update(key(id), state -> {
            hub.restore(state);
            SharedDocument doc = hub.open(actor, id);
            action.apply(doc, actor);
            return doc.state();
        }).orElseThrow(this::notFound);
        return view(hub.restore(after), actor);
    }

    private SharedDocument load(String id, String actor) {
        DocumentHub hub = hub();
        hub.restore(store.read(key(id)).orElseThrow(this::notFound));
        return hub.open(actor, id);
    }

    private DocView view(SharedDocument doc, String actor) {
        boolean guest = isGuest(actor);
        var versions = doc.versions().stream()
                .map(v -> new VersionInfo(v.number(), v.authorId(), v.savedAt(), v.title())).toList();
        return new DocView(doc.id(), doc.title(), doc.content(), doc.ownerId(), doc.status(), doc.revision(),
                doc.submittedBy(), doc.approvedBy(), doc.approvedAt(), !guest && doc.isOwner(actor),
                !guest && doc.canEdit(actor) && doc.status() == Status.DRAFT,
                guest ? Set.of() : doc.nextActions(actor), doc.permissions(),
                versions, doc.comments(), doc.workflow());
    }

    private DocumentHub hub() {
        var workspace = directory.currentWorkspace();
        Set<String> members = workspace.members().stream()
                .map(WorkspaceDirectory.Member::id).collect(Collectors.toUnmodifiableSet());
        return new DocumentHub(members, DocumentConfig.approverIds(workspace), clock);
    }

    // Module 1 GUEST role is view-only
    private boolean isGuest(String actor) {
        return directory.currentWorkspace().members().stream()
                .anyMatch(m -> m.id().equals(actor) && "GUEST".equals(m.role()));
    }

    private void requireNotGuest(String actor) {
        if (isGuest(actor)) {
            throw new DocumentRefused(DocumentRefused.Reason.NO_EDIT_ACCESS, "Guests can only view documents.");
        }
    }

    private String actor() {
        var attributes = (ServletRequestAttributes) RequestContextHolder.currentRequestAttributes();
        return actingMember.memberId(attributes.getRequest());
    }

    private String workspaceId() {
        return directory.currentWorkspace().id();
    }

    private DocKey key(String id) {
        return new DocKey(workspaceId(), id);
    }

    private DocumentRefused notFound() {
        return new DocumentRefused(DocumentRefused.Reason.NOT_FOUND, "This document does not exist.");
    }

    @ExceptionHandler(DocumentRefused.class)
    ResponseEntity<Problem> refused(DocumentRefused error) {
        HttpStatus status = switch (error.reason()) {
            case NOT_FOUND -> HttpStatus.NOT_FOUND;
            case NOT_MEMBER -> HttpStatus.BAD_REQUEST;
            case NO_ACCESS, NO_EDIT_ACCESS, NOT_OWNER, NOT_APPROVER, NOT_COMMENT_AUTHOR -> HttpStatus.FORBIDDEN;
            case DOCUMENT_LOCKED, DOCUMENT_CHANGED, ALREADY_CURRENT, SELF_APPROVAL, INVALID_TRANSITION ->
                    HttpStatus.CONFLICT;
        };
        return ResponseEntity.status(status).body(new Problem(error.reason().name(), error.getMessage()));
    }

    @ExceptionHandler(IllegalArgumentException.class)
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    Problem invalid(IllegalArgumentException error) {
        return new Problem("INVALID_INPUT", error.getMessage());
    }

    @ExceptionHandler({HttpMessageNotReadableException.class, MethodArgumentTypeMismatchException.class})
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    Problem invalidBody() {
        return new Problem("INVALID_INPUT", "Check the form values and try again.");
    }

    @ExceptionHandler(CannotAcquireLockException.class)
    @ResponseStatus(HttpStatus.CONFLICT)
    Problem busy() {
        return new Problem("DOCUMENT_BUSY", "The document is busy. Try again.");
    }
}
