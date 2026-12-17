package edu.wif3006.messaging;

import static edu.wif3006.messaging.MessageRefused.Reason.*;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

// one channel and its messages
public final class Channel {
    public static final int MAX_NAME = 40;
    public static final int MAX_DESCRIPTION = 200;
    public static final int MAX_TEXT = 2000;
    public static final int MAX_PINS = 3;

    // everything needed to save and reload a channel
    public record State(String id, String name, String description, boolean privateChannel, String ownerId,
                        Instant createdAt, Set<String> memberIds, List<Message> messages, long nextMessageId) {
        public State {
            memberIds = Set.copyOf(memberIds);
            messages = List.copyOf(messages);
        }
    }

    public record ReplyThread(Message parent, List<Message> replies) {}

    private final String id;
    private final String ownerId;
    private final boolean privateChannel;
    private final Instant createdAt;
    private final Set<String> workspaceMembers;
    private final Moderation moderation;
    private final Clock clock;
    private final Set<String> memberIds;
    private final List<Message> messages;
    private String name;
    private String description;
    private long nextMessageId;

    Channel(State state, Set<String> workspaceMembers, Moderation moderation, Clock clock) {
        this.id = state.id();
        this.name = state.name();
        this.description = state.description();
        this.privateChannel = state.privateChannel();
        this.ownerId = state.ownerId();
        this.createdAt = state.createdAt();
        this.memberIds = new LinkedHashSet<>(state.memberIds());
        this.messages = new ArrayList<>(state.messages());
        this.nextMessageId = state.nextMessageId();
        this.workspaceMembers = workspaceMembers;
        this.moderation = moderation;
        this.clock = clock;
    }

    static State newState(String id, String ownerId, String name, String description, boolean privateChannel,
                          Instant at) {
        return new State(id, name, description, privateChannel, ownerId, at,
                privateChannel ? Set.of(ownerId) : Set.of(), List.of(), 1);
    }

    // UC-2.1 manage channel
    public synchronized void rename(String actorId, String newName, String newDescription) {
        requireOwner(actorId);
        String cleanName = cleanName(newName);
        String cleanDescription = cleanDescription(newDescription);
        moderation.check(cleanName + "\n" + cleanDescription);
        name = cleanName;
        description = cleanDescription;
    }

    public synchronized void addMember(String actorId, String memberId) {
        requireOwner(actorId);
        if (!privateChannel) {
            throw new IllegalArgumentException("Everyone in the workspace can already see a public channel.");
        }
        if (!workspaceMembers.contains(memberId)) {
            throw new MessageRefused(NOT_MEMBER, memberId + " is not a workspace member.");
        }
        memberIds.add(memberId);
    }

    public synchronized void removeMember(String actorId, String memberId) {
        requireOwner(actorId);
        if (memberId.equals(ownerId)) {
            throw new IllegalArgumentException("The owner cannot be removed from the channel.");
        }
        memberIds.remove(memberId);
    }

    // UC-2.1 manage messages
    public synchronized Message post(String actorId, String text) {
        requireAccess(actorId);
        return add(actorId, text, null);
    }

    public synchronized Message edit(String actorId, long messageId, String text) {
        requireAccess(actorId);
        Message message = find(messageId);
        if (!message.authorId().equals(actorId)) {
            throw new MessageRefused(NOT_AUTHOR, "Only the author can edit this message.");
        }
        String clean = cleanText(text);
        moderation.check(clean);
        Message edited = message.withText(clean, clock.instant());
        replace(edited);
        return edited;
    }

    // the author or the channel owner can delete; deleting a message also deletes its replies
    public synchronized void delete(String actorId, long messageId) {
        requireAccess(actorId);
        Message message = find(messageId);
        if (!message.authorId().equals(actorId) && !isOwner(actorId)) {
            throw new MessageRefused(NOT_AUTHOR, "Only the author or the channel owner can delete this message.");
        }
        messages.removeIf(m -> m.id() == messageId || Long.valueOf(messageId).equals(m.parentId()));
    }

    // top-level messages, oldest first, as a feed shows them
    public synchronized List<Message> feed(String actorId) {
        requireAccess(actorId);
        return messages.stream().filter(m -> !m.reply()).toList();
    }

    // UC-2.2 threaded replies
    public synchronized Message reply(String actorId, long parentId, String text) {
        requireAccess(actorId);
        Message parent = find(parentId);
        if (parent.reply()) {
            throw new MessageRefused(NESTED_REPLY, "Reply to the thread's first message instead.");
        }
        return add(actorId, text, parentId);
    }

    public synchronized ReplyThread thread(String actorId, long parentId) {
        requireAccess(actorId);
        Message parent = find(parentId);
        if (parent.reply()) {
            throw new MessageRefused(NESTED_REPLY, "This message is a reply; open its thread instead.");
        }
        return new ReplyThread(parent, messages.stream().filter(m -> Long.valueOf(parentId).equals(m.parentId())).toList());
    }

    public synchronized int replyCount(long parentId) {
        return (int) messages.stream().filter(m -> Long.valueOf(parentId).equals(m.parentId())).count();
    }

    // UC-2.4 pin announcements
    public synchronized Message pin(String actorId, long messageId) {
        requireOwner(actorId);
        Message message = find(messageId);
        if (message.reply()) {
            throw new MessageRefused(REPLY_NOT_PINNABLE, "Only a channel message can be pinned, not a reply.");
        }
        if (message.pinned()) {
            return message;
        }
        if (messages.stream().filter(Message::pinned).count() >= MAX_PINS) {
            throw new MessageRefused(PIN_LIMIT_REACHED, "A channel can have at most " + MAX_PINS
                    + " pinned announcements. Unpin one first.");
        }
        Message pinned = message.withPin(actorId, clock.instant());
        replace(pinned);
        return pinned;
    }

    public synchronized void unpin(String actorId, long messageId) {
        requireOwner(actorId);
        replace(find(messageId).withPin(null, null));
    }

    // most recently pinned first
    public synchronized List<Message> pinned(String actorId) {
        requireAccess(actorId);
        return messages.stream().filter(Message::pinned)
                .sorted(Comparator.comparing(Message::pinnedAt).reversed()).toList();
    }

    // access
    public synchronized boolean canView(String memberId) {
        return workspaceMembers.contains(memberId) && (!privateChannel || memberIds.contains(memberId));
    }

    public boolean isOwner(String memberId) {
        return ownerId.equals(memberId);
    }

    // read
    public String id() { return id; }
    public synchronized String name() { return name; }
    public synchronized String description() { return description; }
    public boolean privateChannel() { return privateChannel; }
    public String ownerId() { return ownerId; }
    public Instant createdAt() { return createdAt; }
    public synchronized Set<String> memberIds() { return Set.copyOf(memberIds); }

    // every message including replies, for search and storage
    synchronized List<Message> allMessages() {
        return List.copyOf(messages);
    }

    public synchronized State state() {
        return new State(id, name, description, privateChannel, ownerId, createdAt, memberIds, messages, nextMessageId);
    }

    // helpers
    private Message add(String actorId, String text, Long parentId) {
        String clean = cleanText(text);
        moderation.check(clean);
        Message message = new Message(nextMessageId++, id, actorId, clean, parentId, clock.instant(), null, null, null);
        messages.add(message);
        return message;
    }

    private Message find(long messageId) {
        return messages.stream().filter(m -> m.id() == messageId).findFirst()
                .orElseThrow(() -> new MessageRefused(NOT_FOUND, "This message does not exist."));
    }

    private void replace(Message changed) {
        messages.replaceAll(m -> m.id() == changed.id() ? changed : m);
    }

    private void requireAccess(String actorId) {
        if (!workspaceMembers.contains(actorId)) {
            throw new MessageRefused(NOT_MEMBER, actorId + " is not a workspace member.");
        }
        if (!canView(actorId)) {
            throw new MessageRefused(NO_ACCESS, "This channel is private.");
        }
    }

    private void requireOwner(String actorId) {
        requireAccess(actorId);
        if (!isOwner(actorId)) {
            throw new MessageRefused(NOT_CHANNEL_OWNER, "Only the channel owner can do this.");
        }
    }

    static String cleanName(String value) {
        String clean = value == null ? "" : value.trim().replaceFirst("^#+", "").trim();
        if (clean.isEmpty() || clean.length() > MAX_NAME) {
            throw new IllegalArgumentException("Channel name must be 1 to " + MAX_NAME + " characters.");
        }
        return clean;
    }

    static String cleanDescription(String value) {
        String clean = value == null ? "" : value.trim();
        if (clean.length() > MAX_DESCRIPTION) {
            throw new IllegalArgumentException("Description must be at most " + MAX_DESCRIPTION + " characters.");
        }
        return clean;
    }

    static String cleanText(String value) {
        String clean = value == null ? "" : value.strip();
        if (clean.isEmpty() || clean.length() > MAX_TEXT) {
            throw new IllegalArgumentException("Message must be 1 to " + MAX_TEXT + " characters.");
        }
        return clean;
    }
}
