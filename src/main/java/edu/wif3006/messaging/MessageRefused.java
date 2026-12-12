package edu.wif3006.messaging;

// a messaging rule was broken
public final class MessageRefused extends IllegalStateException {
    public enum Reason {
        NOT_FOUND, NOT_MEMBER, NO_ACCESS, NOT_CHANNEL_OWNER, NOT_AUTHOR, CHANNEL_EXISTS,
        BLOCKED_BY_FILTER, NESTED_REPLY, REPLY_NOT_PINNABLE, PIN_LIMIT_REACHED
    }

    private final Reason reason;

    public MessageRefused(Reason reason, String message) {
        super(message);
        this.reason = reason;
    }

    public Reason reason() {
        return reason;
    }
}
