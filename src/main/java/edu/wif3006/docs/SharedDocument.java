package edu.wif3006.docs;

import static edu.wif3006.docs.DocumentRefused.Reason.*;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

public final class SharedDocument {
    public enum Status { DRAFT, IN_REVIEW, APPROVED }

    public enum Access { VIEW, EDIT }

    public enum Action { SUBMIT, APPROVE, REJECT, REOPEN }

    public record Version(int number, String authorId, Instant savedAt, String title, String content) {}

    public record Comment(int id, String authorId, String text, int versionNumber, Instant createdAt, boolean resolved) {}

    public record WorkflowEvent(Status from, Status to, String byId, Instant at, String reason) {}

    // saved form of a document
    public record State(String id, String ownerId, Status status, String submittedBy, String approvedBy,
                        Instant approvedAt, int nextCommentId, List<Version> versions,
                        Map<String, Access> permissions, List<Comment> comments, List<WorkflowEvent> workflow) {
        public State {
            if (versions.isEmpty()) {
                throw new IllegalArgumentException("A document needs at least one version.");
            }
            versions = List.copyOf(versions);
            permissions = Map.copyOf(permissions);
            comments = List.copyOf(comments);
            workflow = List.copyOf(workflow);
        }
    }

    static final int MAX_TITLE = 120;
    static final int MAX_COMMENT = 1000;

    private final String id;
    private final String ownerId;
    private final Set<String> memberIds;
    private final Set<String> approverIds;
    private final Clock clock;
    private final List<Version> versions = new ArrayList<>();
    private final Map<String, Access> permissions = new LinkedHashMap<>();
    private final List<Comment> comments = new ArrayList<>();
    private final List<WorkflowEvent> workflow = new ArrayList<>();
    private Status status;
    private String submittedBy;
    private String approvedBy;
    private Instant approvedAt;
    private int nextCommentId;

    SharedDocument(State state, Set<String> memberIds, Set<String> approverIds, Clock clock) {
        this.id = state.id();
        this.ownerId = state.ownerId();
        this.memberIds = memberIds;
        this.approverIds = approverIds;
        this.clock = clock;
        this.status = state.status();
        this.submittedBy = state.submittedBy();
        this.approvedBy = state.approvedBy();
        this.approvedAt = state.approvedAt();
        this.nextCommentId = state.nextCommentId();
        versions.addAll(state.versions());
        permissions.putAll(state.permissions());
        comments.addAll(state.comments());
        workflow.addAll(state.workflow());
    }

    static State newState(String id, String ownerId, String title, String content, Instant now) {
        Version first = new Version(1, ownerId, now, requireTitle(title), requireContent(content));
        return new State(id, ownerId, Status.DRAFT, null, null, null, 1,
                List.of(first), Map.of(), List.of(), List.of());
    }

    public synchronized State state() {
        return new State(id, ownerId, status, submittedBy, approvedBy, approvedAt, nextCommentId,
                versions, permissions, comments, workflow);
    }

    public String id() { return id; }
    public String ownerId() { return ownerId; }
    public synchronized Status status() { return status; }
    public synchronized String submittedBy() { return submittedBy; }
    public synchronized String approvedBy() { return approvedBy; }
    public synchronized Instant approvedAt() { return approvedAt; }
    public synchronized int revision() { return versions.size(); }
    public synchronized String title() { return current().title(); }
    public synchronized String content() { return current().content(); }

    // access
    public synchronized boolean canView(String memberId) {
        return isOwner(memberId) || permissions.containsKey(memberId)
                || (status == Status.IN_REVIEW && approverIds.contains(memberId));
    }

    public synchronized boolean canEdit(String memberId) {
        return isOwner(memberId) || permissions.get(memberId) == Access.EDIT;
    }

    public boolean isOwner(String memberId) {
        return ownerId.equals(memberId);
    }

    // UC-4.1 edit
    public synchronized void edit(String actorId, int baseRevision, String title, String content) {
        requireEditableDraft(actorId);
        if (baseRevision != revision()) {
            throw new DocumentRefused(DOCUMENT_CHANGED, "Someone else saved this document. Reload and try again.");
        }
        saveVersion(actorId, requireTitle(title), requireContent(content));
    }

    // UC-4.2 version history
    public synchronized List<Version> versions() {
        List<Version> newestFirst = new ArrayList<>(versions);
        Collections.reverse(newestFirst);
        return newestFirst;
    }

    public synchronized Version version(int number) {
        if (number < 1 || number > versions.size()) {
            throw new DocumentRefused(NOT_FOUND, "Version " + number + " does not exist.");
        }
        return versions.get(number - 1);
    }

    public synchronized void restore(String actorId, int number) {
        requireEditableDraft(actorId);
        Version old = version(number);
        if (number == revision()) {
            throw new DocumentRefused(ALREADY_CURRENT, "This is already the current version.");
        }
        saveVersion(actorId, old.title(), old.content());
    }

    // UC-4.3 share permissions
    public synchronized Map<String, Access> permissions() {
        return Map.copyOf(permissions);
    }

    public synchronized void share(String actorId, String memberId, Access level) {
        requireOwner(actorId);
        requireOtherMember(memberId);
        if (level == null) {
            throw new IllegalArgumentException("Choose VIEW or EDIT access.");
        }
        permissions.put(memberId, level);
    }

    public synchronized void revoke(String actorId, String memberId) {
        requireOwner(actorId);
        requireOtherMember(memberId);
        permissions.remove(memberId);
    }

    // UC-4.4 comments
    public synchronized List<Comment> comments() {
        return List.copyOf(comments);
    }

    public synchronized Comment addComment(String actorId, String text) {
        if (!canView(actorId)) {
            throw new DocumentRefused(NO_ACCESS, "You do not have access to this document.");
        }
        Comment comment = new Comment(nextCommentId++, actorId, requireComment(text), revision(),
                clock.instant(), false);
        comments.add(comment);
        return comment;
    }

    public synchronized void editComment(String actorId, int commentId, String text) {
        Comment comment = ownComment(actorId, commentId);
        replace(comment, new Comment(comment.id(), comment.authorId(), requireComment(text),
                comment.versionNumber(), comment.createdAt(), comment.resolved()));
    }

    public synchronized void deleteComment(String actorId, int commentId) {
        comments.remove(ownComment(actorId, commentId));
    }

    public synchronized void resolveComment(String actorId, int commentId, boolean resolved) {
        requireOwner(actorId);
        Comment comment = comment(commentId);
        replace(comment, new Comment(comment.id(), comment.authorId(), comment.text(),
                comment.versionNumber(), comment.createdAt(), resolved));
    }

    // UC-4.5 draft to approved workflow
    public synchronized List<WorkflowEvent> workflow() {
        return List.copyOf(workflow);
    }

    public synchronized Set<Action> nextActions(String memberId) {
        Set<Action> actions = EnumSet.noneOf(Action.class);
        if (status == Status.DRAFT && canEdit(memberId)) {
            actions.add(Action.SUBMIT);
        }
        if (status == Status.IN_REVIEW && approverIds.contains(memberId) && !memberId.equals(submittedBy)) {
            actions.add(Action.APPROVE);
            actions.add(Action.REJECT);
        }
        if (status == Status.APPROVED && isOwner(memberId)) {
            actions.add(Action.REOPEN);
        }
        return actions;
    }

    public synchronized void submit(String actorId) {
        if (!canEdit(actorId)) {
            throw new DocumentRefused(NO_EDIT_ACCESS, "You need edit access to submit this document.");
        }
        move(actorId, Status.DRAFT, Status.IN_REVIEW, null);
        submittedBy = actorId;
    }

    public synchronized void approve(String actorId) {
        requireReviewer(actorId);
        move(actorId, Status.IN_REVIEW, Status.APPROVED, null);
        approvedBy = actorId;
        approvedAt = clock.instant();
    }

    public synchronized void reject(String actorId, String reason) {
        requireReviewer(actorId);
        if (reason == null || reason.isBlank()) {
            throw new IllegalArgumentException("Give a reason for rejecting.");
        }
        move(actorId, Status.IN_REVIEW, Status.DRAFT, reason.strip());
        submittedBy = null;
    }

    public synchronized void reopen(String actorId) {
        requireOwner(actorId);
        move(actorId, Status.APPROVED, Status.DRAFT, null);
        submittedBy = null;
        approvedBy = null;
        approvedAt = null;
    }

    // helpers
    private Version current() {
        return versions.get(versions.size() - 1);
    }

    private void saveVersion(String actorId, String title, String content) {
        versions.add(new Version(versions.size() + 1, actorId, clock.instant(), title, content));
    }

    private void move(String actorId, Status from, Status to, String reason) {
        if (status != from) {
            throw new DocumentRefused(INVALID_TRANSITION, "A " + status + " document cannot move to " + to + ".");
        }
        status = to;
        workflow.add(new WorkflowEvent(from, to, actorId, clock.instant(), reason));
    }

    private void requireEditableDraft(String actorId) {
        if (!canEdit(actorId)) {
            throw new DocumentRefused(NO_EDIT_ACCESS, "You can only read this document.");
        }
        if (status != Status.DRAFT) {
            throw new DocumentRefused(DOCUMENT_LOCKED, "This document is " + status + " and cannot be changed.");
        }
    }

    private void requireOwner(String actorId) {
        if (!isOwner(actorId)) {
            throw new DocumentRefused(NOT_OWNER, "Only the owner can do this.");
        }
    }

    private void requireReviewer(String actorId) {
        if (!approverIds.contains(actorId)) {
            throw new DocumentRefused(NOT_APPROVER, "Only an approver can do this.");
        }
        if (actorId.equals(submittedBy)) {
            throw new DocumentRefused(SELF_APPROVAL, "You cannot review your own submission.");
        }
    }

    private void requireOtherMember(String memberId) {
        if (!memberIds.contains(memberId)) {
            throw new DocumentRefused(NOT_MEMBER, memberId + " is not a workspace member.");
        }
        if (isOwner(memberId)) {
            throw new IllegalArgumentException("The owner always has full access.");
        }
    }

    private Comment comment(int commentId) {
        return comments.stream().filter(c -> c.id() == commentId).findFirst()
                .orElseThrow(() -> new DocumentRefused(NOT_FOUND, "This comment no longer exists."));
    }

    private Comment ownComment(String actorId, int commentId) {
        Comment comment = comment(commentId);
        if (!comment.authorId().equals(actorId) || !canView(actorId)) {
            throw new DocumentRefused(NOT_COMMENT_AUTHOR, "You can only change your own comments.");
        }
        return comment;
    }

    private void replace(Comment old, Comment updated) {
        comments.set(comments.indexOf(old), updated);
    }

    static String requireTitle(String title) {
        if (title == null || title.isBlank() || title.strip().length() > MAX_TITLE) {
            throw new IllegalArgumentException("Title must be 1 to " + MAX_TITLE + " characters.");
        }
        return title.strip();
    }

    private static String requireContent(String content) {
        if (content == null) {
            throw new IllegalArgumentException("Content is required.");
        }
        return content;
    }

    private static String requireComment(String text) {
        if (text == null || text.isBlank() || text.strip().length() > MAX_COMMENT) {
            throw new IllegalArgumentException("Comment must be 1 to " + MAX_COMMENT + " characters.");
        }
        return text.strip();
    }
}
