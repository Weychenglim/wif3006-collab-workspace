package edu.wif3006.messaging;

import java.time.Instant;

// one chat message; parentId is set for a threaded reply
public record Message(long id, String channelId, String authorId, String text, Long parentId,
                      Instant createdAt, Instant editedAt, String pinnedBy, Instant pinnedAt) {

    public boolean reply() {
        return parentId != null;
    }

    public boolean pinned() {
        return pinnedBy != null;
    }

    Message withText(String newText, Instant at) {
        return new Message(id, channelId, authorId, newText, parentId, createdAt, at, pinnedBy, pinnedAt);
    }

    Message withPin(String by, Instant at) {
        return new Message(id, channelId, authorId, text, parentId, createdAt, editedAt, by, at);
    }
}
