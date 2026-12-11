package edu.wif3006.docs;

// a document rule was broken
public final class DocumentRefused extends IllegalStateException {
    public enum Reason {
        NOT_FOUND, NOT_MEMBER, NO_ACCESS, NO_EDIT_ACCESS, NOT_OWNER, NOT_APPROVER, NOT_COMMENT_AUTHOR,
        DOCUMENT_LOCKED, DOCUMENT_CHANGED, ALREADY_CURRENT, SELF_APPROVAL, INVALID_TRANSITION
    }

    private final Reason reason;

    public DocumentRefused(Reason reason, String message) {
        super(message);
        this.reason = reason;
    }

    public Reason reason() {
        return reason;
    }
}
