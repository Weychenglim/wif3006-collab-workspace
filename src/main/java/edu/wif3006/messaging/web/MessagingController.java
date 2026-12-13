package edu.wif3006.messaging.web;

import edu.wif3006.docs.web.ActingMember;
import edu.wif3006.kanban.web.WorkspaceDirectory;
import edu.wif3006.messaging.Channel;
import edu.wif3006.messaging.Channel.State;
import edu.wif3006.messaging.ChannelHub;
import edu.wif3006.messaging.Message;
import edu.wif3006.messaging.MessageFilter;
import edu.wif3006.messaging.MessageRefused;
import edu.wif3006.messaging.web.JdbcChannelStore.ChannelKey;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.function.BiFunction;
import java.util.stream.Collectors;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

// channel messaging REST API
@RestController
@RequestMapping("/api")
class MessagingController {
    private final JdbcChannelStore store;
    private final WorkspaceDirectory directory;
    private final ObjectProvider<MessageFilter> filters;
    private final ActingMember actingMember;
    private final Clock clock;

    MessagingController(JdbcChannelStore store, WorkspaceDirectory directory, ObjectProvider<MessageFilter> filters,
                        ActingMember actingMember, Clock clock) {
        this.store = store;
        this.directory = directory;
        this.filters = filters;
        this.actingMember = actingMember;
        this.clock = clock;
    }

    record ChannelList(String actingId, List<WorkspaceDirectory.Member> members, List<String> filters,
                       List<ChannelSummary> channels) {}
    record ChannelSummary(String id, String name, String description, boolean privateChannel, String ownerId,
                          int messageCount) {}
    record MessageView(long id, String channelId, String authorId, String text, Long parentId, Instant createdAt,
                       Instant editedAt, String pinnedBy, Instant pinnedAt, int replyCount, boolean canEdit,
                       boolean canDelete) {}
    record ChannelView(String id, String name, String description, boolean privateChannel, String ownerId,
                       boolean owner, List<String> memberIds, List<MessageView> pinned, List<MessageView> messages) {}
    record ThreadView(MessageView parent, List<MessageView> replies) {}
    record SearchHitView(String channelId, String channelName, MessageView message) {}
    record SearchResult(String query, List<SearchHitView> hits) {}
    record NewChannel(String name, String description, boolean privateChannel) {}
    record ChannelDetails(String name, String description) {}
    record MessageText(String text) {}
    record Problem(String code, String message) {}

    // UC-2.1 manage channels
    @GetMapping("/channels")
    ChannelList list() {
        String actor = actor();
        ChannelHub hub = loadAll();
        var channels = hub.visibleTo(actor).stream()
                .map(c -> new ChannelSummary(c.id(), c.name(), c.description(), c.privateChannel(), c.ownerId(),
                        c.feed(actor).size()))
                .toList();
        return new ChannelList(actor, directory.currentWorkspace().members(), hub.activeFilters(), channels);
    }

    @PostMapping("/channels")
    @ResponseStatus(HttpStatus.CREATED)
    ChannelView create(@RequestBody NewChannel input) {
        String actor = actor();
        Channel channel = loadAll().create(actor, input.name(), input.description(), input.privateChannel());
        store.insert(workspaceId(), channel.state());
        return view(channel, actor);
    }

    @GetMapping("/channels/{id}")
    ChannelView open(@PathVariable String id) {
        String actor = actor();
        return view(load(id, actor), actor);
    }

    @PutMapping("/channels/{id}")
    ChannelView rename(@PathVariable String id, @RequestBody ChannelDetails input) {
        return change(id, (channel, actor) -> channel.rename(actor, input.name(), input.description()));
    }

    @DeleteMapping("/channels/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void delete(@PathVariable String id) {
        String actor = actor();
        ChannelHub hub = hub();
        if (!store.delete(key(id), state -> {
            hub.restore(state);
            hub.delete(actor, id);
        })) {
            throw notFound("This channel does not exist.");
        }
    }

    @PutMapping("/channels/{id}/members/{memberId}")
    ChannelView addMember(@PathVariable String id, @PathVariable String memberId) {
        return change(id, (channel, actor) -> channel.addMember(actor, memberId));
    }

    @DeleteMapping("/channels/{id}/members/{memberId}")
    ChannelView removeMember(@PathVariable String id, @PathVariable String memberId) {
        return change(id, (channel, actor) -> channel.removeMember(actor, memberId));
    }

    // UC-2.1 manage messages
    @PostMapping("/channels/{id}/messages")
    @ResponseStatus(HttpStatus.CREATED)
    ChannelView post(@PathVariable String id, @RequestBody MessageText input) {
        return change(id, (channel, actor) -> channel.post(actor, input.text()));
    }

    @PutMapping("/channels/{id}/messages/{messageId}")
    ChannelView edit(@PathVariable String id, @PathVariable long messageId, @RequestBody MessageText input) {
        return change(id, (channel, actor) -> channel.edit(actor, messageId, input.text()));
    }

    @DeleteMapping("/channels/{id}/messages/{messageId}")
    ChannelView deleteMessage(@PathVariable String id, @PathVariable long messageId) {
        return change(id, (channel, actor) -> channel.delete(actor, messageId));
    }

    // UC-2.2 threaded replies
    @GetMapping("/channels/{id}/messages/{messageId}/thread")
    ThreadView thread(@PathVariable String id, @PathVariable long messageId) {
        String actor = actor();
        return thread(load(id, actor), actor, messageId);
    }

    @PostMapping("/channels/{id}/messages/{messageId}/replies")
    @ResponseStatus(HttpStatus.CREATED)
    ThreadView reply(@PathVariable String id, @PathVariable long messageId, @RequestBody MessageText input) {
        return apply(id, (channel, actor) -> channel.reply(actor, messageId, input.text()),
                (channel, actor) -> thread(channel, actor, messageId));
    }

    // UC-2.4 pin announcements
    @PutMapping("/channels/{id}/messages/{messageId}/pin")
    ChannelView pin(@PathVariable String id, @PathVariable long messageId) {
        return change(id, (channel, actor) -> channel.pin(actor, messageId));
    }

    @DeleteMapping("/channels/{id}/messages/{messageId}/pin")
    ChannelView unpin(@PathVariable String id, @PathVariable long messageId) {
        return change(id, (channel, actor) -> channel.unpin(actor, messageId));
    }

    // UC-2.5 search messages by keyword
    @GetMapping("/messages/search")
    SearchResult search(@RequestParam("q") String query, @RequestParam(value = "channel", required = false) String channelId) {
        String actor = actor();
        ChannelHub hub = loadAll();
        var hits = hub.search(actor, query, channelId).stream()
                .map(hit -> new SearchHitView(hit.channelId(), hit.channelName(),
                        message(hub.open(actor, hit.channelId()), hit.message(), actor)))
                .toList();
        return new SearchResult(query.trim(), hits);
    }

    // helpers
    private interface ChannelAction {
        void apply(Channel channel, String actor);
    }

    private ChannelView change(String id, ChannelAction action) {
        return apply(id, action, this::view);
    }

    // lock and load the channel, run the action, save, then build the reply from the saved state
    private <T> T apply(String id, ChannelAction action, BiFunction<Channel, String, T> result) {
        String actor = actor();
        ChannelHub hub = hub();
        State after = store.update(key(id), state -> {
            hub.restore(state);
            Channel channel = hub.open(actor, id);
            action.apply(channel, actor);
            return channel.state();
        }).orElseThrow(() -> notFound("This channel does not exist."));
        return result.apply(hub.restore(after), actor);
    }

    private Channel load(String id, String actor) {
        ChannelHub hub = hub();
        hub.restore(store.read(key(id)).orElseThrow(() -> notFound("This channel does not exist.")));
        return hub.open(actor, id);
    }

    private ChannelHub loadAll() {
        ChannelHub hub = hub();
        store.list(workspaceId()).forEach(hub::restore);
        return hub;
    }

    private ChannelView view(Channel channel, String actor) {
        return new ChannelView(channel.id(), channel.name(), channel.description(), channel.privateChannel(),
                channel.ownerId(), channel.isOwner(actor), channel.memberIds().stream().sorted().toList(),
                channel.pinned(actor).stream().map(m -> message(channel, m, actor)).toList(),
                channel.feed(actor).stream().map(m -> message(channel, m, actor)).toList());
    }

    private ThreadView thread(Channel channel, String actor, long parentId) {
        Channel.ReplyThread thread = channel.thread(actor, parentId);
        return new ThreadView(message(channel, thread.parent(), actor),
                thread.replies().stream().map(m -> message(channel, m, actor)).toList());
    }

    private MessageView message(Channel channel, Message m, String actor) {
        boolean author = m.authorId().equals(actor);
        return new MessageView(m.id(), m.channelId(), m.authorId(), m.text(), m.parentId(), m.createdAt(),
                m.editedAt(), m.pinnedBy(), m.pinnedAt(), m.reply() ? 0 : channel.replyCount(m.id()), author,
                author || channel.isOwner(actor));
    }

    private ChannelHub hub() {
        Set<String> members = directory.currentWorkspace().members().stream()
                .map(WorkspaceDirectory.Member::id).collect(Collectors.toUnmodifiableSet());
        return new ChannelHub(members, filters.orderedStream().toList(), clock);
    }

    private String actor() {
        var attributes = (ServletRequestAttributes) RequestContextHolder.currentRequestAttributes();
        return actingMember.memberId(attributes.getRequest());
    }

    private String workspaceId() {
        return directory.currentWorkspace().id();
    }

    private ChannelKey key(String id) {
        return new ChannelKey(workspaceId(), id);
    }

    private static MessageRefused notFound(String message) {
        return new MessageRefused(MessageRefused.Reason.NOT_FOUND, message);
    }

    // errors
    @ExceptionHandler(MessageRefused.class)
    ResponseEntity<Problem> refused(MessageRefused error) {
        HttpStatus status = switch (error.reason()) {
            case NOT_FOUND -> HttpStatus.NOT_FOUND;
            case NOT_MEMBER -> HttpStatus.BAD_REQUEST;
            case NO_ACCESS, NOT_CHANNEL_OWNER, NOT_AUTHOR -> HttpStatus.FORBIDDEN;
            case BLOCKED_BY_FILTER -> HttpStatus.UNPROCESSABLE_ENTITY;
            case CHANNEL_EXISTS, NESTED_REPLY, REPLY_NOT_PINNABLE, PIN_LIMIT_REACHED -> HttpStatus.CONFLICT;
        };
        return ResponseEntity.status(status).body(new Problem(error.reason().name(), error.getMessage()));
    }

    @ExceptionHandler(IllegalArgumentException.class)
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    Problem invalid(IllegalArgumentException error) {
        return new Problem("INVALID_INPUT", error.getMessage());
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    Problem invalidBody() {
        return new Problem("INVALID_INPUT", "Check the form values and try again.");
    }

    @ExceptionHandler(DuplicateKeyException.class)
    @ResponseStatus(HttpStatus.CONFLICT)
    Problem duplicate() {
        return new Problem("CHANNEL_EXISTS", "A channel with that name already exists.");
    }

    @ExceptionHandler(CannotAcquireLockException.class)
    @ResponseStatus(HttpStatus.CONFLICT)
    Problem busy() {
        return new Problem("CHANNEL_BUSY", "The channel is busy. Try again.");
    }
}
