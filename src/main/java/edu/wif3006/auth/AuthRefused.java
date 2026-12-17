package edu.wif3006.auth;

/** Typed domain refusal thrown when an auth, workspace, RBAC, or invite rule is violated. */
public final class AuthRefused extends IllegalStateException {
    public enum Reason {
        INVALID_INPUT,
        DUPLICATE_USER,
        INVALID_CREDENTIALS,
        UNAUTHENTICATED,
        SESSION_EXPIRED,
        FORBIDDEN,
        WORKSPACE_NOT_FOUND,
        WORKSPACE_ARCHIVED,
        USER_NOT_FOUND,
        NOT_MEMBER,
        ALREADY_MEMBER,
        LAST_OWNER_PROTECTED,
        INVITE_NOT_FOUND,
        INVITE_EXPIRED,
        INVITE_REVOKED,
        INVITE_EXHAUSTED
    }

    private final Reason reason;

    public AuthRefused(Reason reason, String message) {
        super(message);
        this.reason = reason;
    }

    public Reason reason() {
        return reason;
    }
}
