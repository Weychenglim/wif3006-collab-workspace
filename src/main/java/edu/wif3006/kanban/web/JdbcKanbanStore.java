package edu.wif3006.kanban.web;

import edu.wif3006.kanban.KanbanBoard;
import edu.wif3006.kanban.KanbanBoard.Column;
import edu.wif3006.kanban.KanbanBoard.Task;
import edu.wif3006.kanban.KanbanWorkspace.BoardSummary;
import java.time.LocalDate;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.BiConsumer;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

@Repository
class JdbcKanbanStore {
    record BoardKey(String workspaceId, String boardId) {}
    record SavedTask(Task task, long revision) {}

    record BoardState(BoardSummary summary, List<SavedTask> tasks, Map<Column, Integer> limits) {
        KanbanBoard restore(Set<String> members, int workloadThreshold) {
            return KanbanBoard.restore(tasks.stream().map(SavedTask::task).toList(), limits,
                    summary.archived(), members, workloadThreshold);
        }
    }

    static class ArchivedBoard extends RuntimeException {}

    private final JdbcTemplate jdbc;
    private final TransactionTemplate transaction;

    JdbcKanbanStore(JdbcTemplate jdbc, PlatformTransactionManager manager) {
        this.jdbc = jdbc;
        this.transaction = new TransactionTemplate(manager);
        this.transaction.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
    }

    List<BoardSummary> list(String workspaceId) {
        return jdbc.query("""
                SELECT id, name, archived FROM kanban_board WHERE workspace_id = ? ORDER BY sort_order
                """, (row, index) -> new BoardSummary(row.getString("id"), row.getString("name"),
                row.getBoolean("archived")), workspaceId);
    }

    BoardSummary create(BoardKey key, String name, KanbanBoard initial) {
        return transaction.execute(status -> {
            jdbc.update("INSERT INTO kanban_board (workspace_id, id, name) VALUES (?, ?, ?)",
                    key.workspaceId(), key.boardId(), name);
            initial.tasks().forEach(task -> insertTask(key, task));
            initial.columnLimits().forEach((column, limit) -> insertLimit(key, column, limit));
            return new BoardSummary(key.boardId(), name, false);
        });
    }

    void seed(BoardKey key, String name, Supplier<KanbanBoard> initial) {
        if (exists(key)) {
            return;
        }
        try {
            create(key, name, initial.get());
        } catch (DuplicateKeyException duplicate) {
            // A second application instance may have seeded the same board first.
            if (!exists(key)) {
                throw duplicate;
            }
        }
    }

    private boolean exists(BoardKey key) {
        return jdbc.queryForObject("""
                SELECT COUNT(*) FROM kanban_board WHERE workspace_id = ? AND id = ?
                """, Integer.class, key.workspaceId(), key.boardId()) > 0;
    }

    Optional<BoardSummary> rename(BoardKey key, String name) {
        return onLockedBoard(key, summary -> {
            requireWritable(summary);
            jdbc.update("UPDATE kanban_board SET name = ? WHERE workspace_id = ? AND id = ?",
                    name, key.workspaceId(), key.boardId());
            return new BoardSummary(key.boardId(), name, false);
        });
    }

    Optional<BoardSummary> archive(BoardKey key) {
        return onLockedBoard(key, summary -> {
            if (!summary.archived()) {
                jdbc.update("UPDATE kanban_board SET archived = TRUE WHERE workspace_id = ? AND id = ?",
                        key.workspaceId(), key.boardId());
            }
            return new BoardSummary(key.boardId(), summary.name(), true);
        });
    }

    Optional<BoardState> read(BoardKey key) {
        return onLockedBoard(key, summary -> readContents(key, summary));
    }

    Optional<BoardState> update(BoardKey key, Set<String> members, int workloadThreshold,
                                BiConsumer<KanbanBoard, BoardState> change) {
        return onLockedBoard(key, summary -> {
            requireWritable(summary);
            BoardState before = readContents(key, summary);
            KanbanBoard board = before.restore(members, workloadThreshold);
            change.accept(board, before);
            saveTasks(key, before.tasks(), board.tasks());
            saveLimits(key, before.limits(), board.columnLimits());
            return readContents(key, summary);
        });
    }

    private <T> Optional<T> onLockedBoard(BoardKey key, Function<BoardSummary, T> action) {
        return transaction.execute(status -> {
            var matches = jdbc.query("""
                    SELECT id, name, archived FROM kanban_board
                    WHERE workspace_id = ? AND id = ? FOR UPDATE
                    """, (row, index) -> new BoardSummary(row.getString("id"), row.getString("name"),
                    row.getBoolean("archived")), key.workspaceId(), key.boardId());
            return matches.stream().findFirst().map(action);
        });
    }

    private static void requireWritable(BoardSummary summary) {
        if (summary.archived()) {
            throw new ArchivedBoard();
        }
    }

    private BoardState readContents(BoardKey key, BoardSummary summary) {
        List<SavedTask> tasks = jdbc.query("""
                SELECT id, title, column_name, due_date, assignee_id, revision FROM kanban_task
                WHERE workspace_id = ? AND board_id = ? ORDER BY sort_order
                """, (row, index) -> new SavedTask(new Task(row.getString("id"), row.getString("title"),
                Column.valueOf(row.getString("column_name")), row.getObject("due_date", LocalDate.class),
                row.getString("assignee_id")), row.getLong("revision")), key.workspaceId(), key.boardId());
        var limits = new EnumMap<Column, Integer>(Column.class);
        jdbc.query("""
                SELECT column_name, max_tasks FROM kanban_column_limit WHERE workspace_id = ? AND board_id = ?
                """, row -> {
            limits.put(Column.valueOf(row.getString("column_name")), row.getInt("max_tasks"));
        }, key.workspaceId(), key.boardId());
        return new BoardState(summary, List.copyOf(tasks), Map.copyOf(limits));
    }

    private void saveTasks(BoardKey key, List<SavedTask> before, List<Task> after) {
        var previous = before.stream().collect(Collectors.toMap(saved -> saved.task().id(), SavedTask::task));
        for (Task task : after) {
            Task prior = previous.remove(task.id());
            if (prior == null) {
                insertTask(key, task);
            } else if (!prior.equals(task)) {
                jdbc.update("""
                        UPDATE kanban_task SET title = ?, column_name = ?, due_date = ?, assignee_id = ?,
                        revision = revision + 1 WHERE workspace_id = ? AND board_id = ? AND id = ?
                        """, task.title(), task.column().name(), task.dueDate(), task.assigneeId(),
                        key.workspaceId(), key.boardId(), task.id());
            }
        }
        for (String removed : previous.keySet()) {
            jdbc.update("DELETE FROM kanban_task WHERE workspace_id = ? AND board_id = ? AND id = ?",
                    key.workspaceId(), key.boardId(), removed);
        }
    }

    private void insertTask(BoardKey key, Task task) {
        jdbc.update("""
                INSERT INTO kanban_task (workspace_id, board_id, id, title, column_name, due_date, assignee_id)
                VALUES (?, ?, ?, ?, ?, ?, ?)
                """, key.workspaceId(), key.boardId(), task.id(), task.title(), task.column().name(),
                task.dueDate(), task.assigneeId());
    }

    private void saveLimits(BoardKey key, Map<Column, Integer> before, Map<Column, Integer> after) {
        for (Column column : Column.values()) {
            Integer previous = before.get(column);
            Integer limit = after.get(column);
            if (previous == null && limit != null) {
                insertLimit(key, column, limit);
            } else if (previous != null && limit == null) {
                jdbc.update("DELETE FROM kanban_column_limit WHERE workspace_id = ? AND board_id = ? AND column_name = ?",
                        key.workspaceId(), key.boardId(), column.name());
            } else if (previous != null && !previous.equals(limit)) {
                jdbc.update("""
                        UPDATE kanban_column_limit SET max_tasks = ?
                        WHERE workspace_id = ? AND board_id = ? AND column_name = ?
                        """, limit, key.workspaceId(), key.boardId(), column.name());
            }
        }
    }

    private void insertLimit(BoardKey key, Column column, int limit) {
        jdbc.update("""
                INSERT INTO kanban_column_limit (workspace_id, board_id, column_name, max_tasks) VALUES (?, ?, ?, ?)
                """, key.workspaceId(), key.boardId(), column.name(), limit);
    }
}
