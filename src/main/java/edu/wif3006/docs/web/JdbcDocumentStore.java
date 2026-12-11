package edu.wif3006.docs.web;

import edu.wif3006.docs.SharedDocument.Access;
import edu.wif3006.docs.SharedDocument.Comment;
import edu.wif3006.docs.SharedDocument.State;
import edu.wif3006.docs.SharedDocument.Status;
import edu.wif3006.docs.SharedDocument.Version;
import edu.wif3006.docs.SharedDocument.WorkflowEvent;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.function.Supplier;
import java.util.function.UnaryOperator;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

// document hub storage
@Repository
class JdbcDocumentStore {
    record DocKey(String workspaceId, String documentId) {}

    private record Row(String id, String ownerId, Status status, String submittedBy, String approvedBy,
                       Instant approvedAt, int nextCommentId) {}

    private final JdbcTemplate jdbc;
    private final TransactionTemplate transaction;

    JdbcDocumentStore(JdbcTemplate jdbc, PlatformTransactionManager manager) {
        this.jdbc = jdbc;
        this.transaction = new TransactionTemplate(manager);
        this.transaction.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
    }

    List<State> list(String workspaceId) {
        return transaction.execute(status -> jdbc.query("""
                SELECT * FROM doc_document WHERE workspace_id = ? ORDER BY sort_order
                """, (row, index) -> row(row), workspaceId).stream()
                .map(row -> contents(new DocKey(workspaceId, row.id()), row)).toList());
    }

    Optional<State> read(DocKey key) {
        return transaction.execute(status -> find(key, false).map(row -> contents(key, row)));
    }

    void insert(String workspaceId, State state) {
        transaction.executeWithoutResult(status -> {
            DocKey key = new DocKey(workspaceId, state.id());
            jdbc.update("""
                    INSERT INTO doc_document (workspace_id, id, owner_id, status, submitted_by, approved_by,
                    approved_at, next_comment_id, revision) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
                    """, workspaceId, state.id(), state.ownerId(), state.status().name(), state.submittedBy(),
                    state.approvedBy(), time(state.approvedAt()), state.nextCommentId(), state.versions().size());
            saveChildren(key, null, state);
        });
    }

    // insert sample documents once
    void seed(String workspaceId, Supplier<List<State>> samples) {
        transaction.executeWithoutResult(status -> {
            Integer count = jdbc.queryForObject("SELECT COUNT(*) FROM doc_document WHERE workspace_id = ?",
                    Integer.class, workspaceId);
            if (count == 0) {
                samples.get().forEach(state -> insert(workspaceId, state));
            }
        });
    }

    // lock the row, apply the change, save what changed
    Optional<State> update(DocKey key, UnaryOperator<State> change) {
        return transaction.execute(status -> find(key, true).map(row -> {
            State before = contents(key, row);
            State after = change.apply(before);
            jdbc.update("""
                    UPDATE doc_document SET status = ?, submitted_by = ?, approved_by = ?, approved_at = ?,
                    next_comment_id = ?, revision = ? WHERE workspace_id = ? AND id = ?
                    """, after.status().name(), after.submittedBy(), after.approvedBy(), time(after.approvedAt()),
                    after.nextCommentId(), after.versions().size(), key.workspaceId(), key.documentId());
            saveChildren(key, before, after);
            return after;
        }));
    }

    boolean delete(DocKey key, Consumer<State> check) {
        return Boolean.TRUE.equals(transaction.execute(status -> find(key, true).map(row -> {
            check.accept(contents(key, row));
            jdbc.update("DELETE FROM doc_document WHERE workspace_id = ? AND id = ?",
                    key.workspaceId(), key.documentId());
            return true;
        }).orElse(false)));
    }

    private Optional<Row> find(DocKey key, boolean lock) {
        return jdbc.query("SELECT * FROM doc_document WHERE workspace_id = ? AND id = ?" + (lock ? " FOR UPDATE" : ""),
                (row, index) -> row(row), key.workspaceId(), key.documentId()).stream().findFirst();
    }

    private State contents(DocKey key, Row row) {
        Object[] args = {key.workspaceId(), key.documentId()};
        List<Version> versions = jdbc.query("""
                SELECT * FROM doc_version WHERE workspace_id = ? AND document_id = ? ORDER BY version_no
                """, (r, i) -> new Version(r.getInt("version_no"), r.getString("author_id"), instant(r, "saved_at"),
                r.getString("title"), r.getString("content")), args);
        Map<String, Access> permissions = new HashMap<>();
        jdbc.query("SELECT * FROM doc_permission WHERE workspace_id = ? AND document_id = ?",
                r -> { permissions.put(r.getString("member_id"), Access.valueOf(r.getString("access_level"))); }, args);
        List<Comment> comments = jdbc.query("""
                SELECT * FROM doc_comment WHERE workspace_id = ? AND document_id = ? ORDER BY id
                """, (r, i) -> new Comment(r.getInt("id"), r.getString("author_id"), r.getString("body"),
                r.getInt("version_number"), instant(r, "created_at"), r.getBoolean("resolved")), args);
        List<WorkflowEvent> workflow = jdbc.query("""
                SELECT * FROM doc_workflow_event WHERE workspace_id = ? AND document_id = ? ORDER BY seq
                """, (r, i) -> new WorkflowEvent(Status.valueOf(r.getString("from_status")),
                Status.valueOf(r.getString("to_status")), r.getString("by_id"), instant(r, "occurred_at"),
                r.getString("reason")), args);
        return new State(row.id(), row.ownerId(), row.status(), row.submittedBy(), row.approvedBy(),
                row.approvedAt(), row.nextCommentId(), versions, permissions, comments, workflow);
    }

    // versions and workflow are only appended, permissions and comments are rewritten
    private void saveChildren(DocKey key, State before, State after) {
        String ws = key.workspaceId();
        String doc = key.documentId();
        int oldVersions = before == null ? 0 : before.versions().size();
        for (Version v : after.versions().subList(oldVersions, after.versions().size())) {
            jdbc.update("""
                    INSERT INTO doc_version (workspace_id, document_id, version_no, author_id, saved_at, title, content)
                    VALUES (?, ?, ?, ?, ?, ?, ?)
                    """, ws, doc, v.number(), v.authorId(), time(v.savedAt()), v.title(), v.content());
        }
        int oldEvents = before == null ? 0 : before.workflow().size();
        for (int seq = oldEvents; seq < after.workflow().size(); seq++) {
            WorkflowEvent e = after.workflow().get(seq);
            jdbc.update("""
                    INSERT INTO doc_workflow_event (workspace_id, document_id, seq, from_status, to_status, by_id,
                    occurred_at, reason) VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                    """, ws, doc, seq + 1, e.from().name(), e.to().name(), e.byId(), time(e.at()), e.reason());
        }
        if (before == null || !before.permissions().equals(after.permissions())) {
            jdbc.update("DELETE FROM doc_permission WHERE workspace_id = ? AND document_id = ?", ws, doc);
            after.permissions().forEach((member, level) -> jdbc.update("""
                    INSERT INTO doc_permission (workspace_id, document_id, member_id, access_level) VALUES (?, ?, ?, ?)
                    """, ws, doc, member, level.name()));
        }
        if (before == null || !before.comments().equals(after.comments())) {
            jdbc.update("DELETE FROM doc_comment WHERE workspace_id = ? AND document_id = ?", ws, doc);
            for (Comment c : after.comments()) {
                jdbc.update("""
                        INSERT INTO doc_comment (workspace_id, document_id, id, author_id, body, version_number,
                        created_at, resolved) VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                        """, ws, doc, c.id(), c.authorId(), c.text(), c.versionNumber(), time(c.createdAt()),
                        c.resolved());
            }
        }
    }

    private static Row row(ResultSet r) throws SQLException {
        return new Row(r.getString("id"), r.getString("owner_id"), Status.valueOf(r.getString("status")),
                r.getString("submitted_by"), r.getString("approved_by"), instant(r, "approved_at"),
                r.getInt("next_comment_id"));
    }

    private static Instant instant(ResultSet r, String column) throws SQLException {
        OffsetDateTime value = r.getObject(column, OffsetDateTime.class);
        return value == null ? null : value.toInstant();
    }

    private static OffsetDateTime time(Instant instant) {
        return instant == null ? null : instant.atOffset(ZoneOffset.UTC);
    }
}
