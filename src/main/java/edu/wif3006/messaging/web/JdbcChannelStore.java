package edu.wif3006.messaging.web;

import edu.wif3006.messaging.Channel.State;
import edu.wif3006.messaging.Message;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.function.UnaryOperator;
import java.util.stream.Collectors;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

// channel messaging storage
@Repository
class JdbcChannelStore {
    record ChannelKey(String workspaceId, String channelId) {}

    private record Row(String id, String name, String description, boolean privateChannel, String ownerId,
                       Instant createdAt, long nextMessageId) {}

    private final JdbcTemplate jdbc;
    private final TransactionTemplate transaction;

    JdbcChannelStore(JdbcTemplate jdbc, PlatformTransactionManager manager) {
        this.jdbc = jdbc;
        this.transaction = new TransactionTemplate(manager);
        this.transaction.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
    }

    List<State> list(String workspaceId) {
        return transaction.execute(status -> jdbc.query("""
                SELECT * FROM msg_channel WHERE workspace_id = ? ORDER BY sort_order
                """, (row, index) -> row(row), workspaceId).stream()
                .map(row -> contents(new ChannelKey(workspaceId, row.id()), row)).toList());
    }

    Optional<State> read(ChannelKey key) {
        return transaction.execute(status -> find(key, false).map(row -> contents(key, row)));
    }

    void insert(String workspaceId, State state) {
        transaction.executeWithoutResult(status -> {
            jdbc.update("""
                    INSERT INTO msg_channel (workspace_id, id, name, description, private_channel, owner_id,
                    created_at, next_message_id) VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                    """, workspaceId, state.id(), state.name(), state.description(), state.privateChannel(),
                    state.ownerId(), time(state.createdAt()), state.nextMessageId());
            saveChildren(new ChannelKey(workspaceId, state.id()), null, state);
        });
    }

    // insert sample channels once
    void seed(String workspaceId, Supplier<List<State>> samples) {
        transaction.executeWithoutResult(status -> {
            Integer count = jdbc.queryForObject("SELECT COUNT(*) FROM msg_channel WHERE workspace_id = ?",
                    Integer.class, workspaceId);
            if (count == 0) {
                samples.get().forEach(state -> insert(workspaceId, state));
            }
        });
    }

    // lock the row, apply the change, save what changed
    Optional<State> update(ChannelKey key, UnaryOperator<State> change) {
        return transaction.execute(status -> find(key, true).map(row -> {
            State before = contents(key, row);
            State after = change.apply(before);
            jdbc.update("""
                    UPDATE msg_channel SET name = ?, description = ?, next_message_id = ?
                    WHERE workspace_id = ? AND id = ?
                    """, after.name(), after.description(), after.nextMessageId(),
                    key.workspaceId(), key.channelId());
            saveChildren(key, before, after);
            return after;
        }));
    }

    boolean delete(ChannelKey key, Consumer<State> check) {
        return Boolean.TRUE.equals(transaction.execute(status -> find(key, true).map(row -> {
            check.accept(contents(key, row));
            jdbc.update("DELETE FROM msg_channel WHERE workspace_id = ? AND id = ?",
                    key.workspaceId(), key.channelId());
            return true;
        }).orElse(false)));
    }

    private Optional<Row> find(ChannelKey key, boolean lock) {
        return jdbc.query("SELECT * FROM msg_channel WHERE workspace_id = ? AND id = ?" + (lock ? " FOR UPDATE" : ""),
                (row, index) -> row(row), key.workspaceId(), key.channelId()).stream().findFirst();
    }

    private State contents(ChannelKey key, Row row) {
        Object[] args = {key.workspaceId(), key.channelId()};
        Set<String> members = new HashSet<>(jdbc.queryForList("""
                SELECT member_id FROM msg_channel_member WHERE workspace_id = ? AND channel_id = ?
                """, String.class, args));
        List<Message> messages = jdbc.query("""
                SELECT * FROM msg_message WHERE workspace_id = ? AND channel_id = ? ORDER BY id
                """, (r, i) -> new Message(r.getLong("id"), key.channelId(), r.getString("author_id"),
                r.getString("body"), r.getObject("parent_id", Long.class), instant(r, "created_at"),
                instant(r, "edited_at"), r.getString("pinned_by"), instant(r, "pinned_at")), args);
        return new State(row.id(), row.name(), row.description(), row.privateChannel(), row.ownerId(),
                row.createdAt(), members, messages, row.nextMessageId());
    }

    // members are rewritten when they change; messages are inserted, updated or deleted one by one
    private void saveChildren(ChannelKey key, State before, State after) {
        String ws = key.workspaceId();
        String channel = key.channelId();
        if (before == null || !before.memberIds().equals(after.memberIds())) {
            jdbc.update("DELETE FROM msg_channel_member WHERE workspace_id = ? AND channel_id = ?", ws, channel);
            after.memberIds().forEach(member -> jdbc.update("""
                    INSERT INTO msg_channel_member (workspace_id, channel_id, member_id) VALUES (?, ?, ?)
                    """, ws, channel, member));
        }
        Map<Long, Message> old = before == null ? Map.of()
                : before.messages().stream().collect(Collectors.toMap(Message::id, Function.identity()));
        Set<Long> kept = after.messages().stream().map(Message::id).collect(Collectors.toSet());
        // replies go first so the parent link never points at a missing row
        old.values().stream().filter(m -> !kept.contains(m.id()))
                .sorted((a, b) -> Boolean.compare(b.reply(), a.reply()))
                .forEach(m -> jdbc.update("DELETE FROM msg_message WHERE workspace_id = ? AND channel_id = ? AND id = ?",
                        ws, channel, m.id()));
        for (Message m : after.messages()) {
            Message previous = old.get(m.id());
            if (previous == null) {
                jdbc.update("""
                        INSERT INTO msg_message (workspace_id, channel_id, id, author_id, body, parent_id, created_at,
                        edited_at, pinned_by, pinned_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                        """, ws, channel, m.id(), m.authorId(), m.text(), m.parentId(), time(m.createdAt()),
                        time(m.editedAt()), m.pinnedBy(), time(m.pinnedAt()));
            } else if (!previous.equals(m)) {
                jdbc.update("""
                        UPDATE msg_message SET body = ?, edited_at = ?, pinned_by = ?, pinned_at = ?
                        WHERE workspace_id = ? AND channel_id = ? AND id = ?
                        """, m.text(), time(m.editedAt()), m.pinnedBy(), time(m.pinnedAt()), ws, channel, m.id());
            }
        }
    }

    private static Row row(ResultSet r) throws SQLException {
        return new Row(r.getString("id"), r.getString("name"), r.getString("description"),
                r.getBoolean("private_channel"), r.getString("owner_id"), instant(r, "created_at"),
                r.getLong("next_message_id"));
    }

    private static Instant instant(ResultSet r, String column) throws SQLException {
        OffsetDateTime value = r.getObject(column, OffsetDateTime.class);
        return value == null ? null : value.toInstant();
    }

    private static OffsetDateTime time(Instant instant) {
        return instant == null ? null : instant.atOffset(ZoneOffset.UTC);
    }
}
