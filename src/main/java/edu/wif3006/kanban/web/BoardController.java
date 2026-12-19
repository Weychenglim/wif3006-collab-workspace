package edu.wif3006.kanban.web;

import edu.wif3006.auth.AuthRefused;
import edu.wif3006.kanban.KanbanBoard;
import edu.wif3006.kanban.KanbanBoard.Column;
import edu.wif3006.kanban.KanbanWorkspace.BoardSummary;
import edu.wif3006.kanban.web.JdbcKanbanStore.BoardKey;
import edu.wif3006.kanban.web.JdbcKanbanStore.BoardState;
import edu.wif3006.kanban.web.JdbcKanbanStore.SavedTask;
import edu.wif3006.kanban.web.WorkspaceDirectory.BoardAccess;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.BiConsumer;
import java.util.stream.Collectors;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api")
class BoardController {
    private final JdbcKanbanStore store;
    private final WorkspaceDirectory directory;
    private final Clock clock;

    BoardController(JdbcKanbanStore store, WorkspaceDirectory directory, Clock clock) {
        this.store = store;
        this.directory = directory;
        this.clock = clock;
    }

    @ModelAttribute("access")
    BoardAccess access(@RequestHeader(value = "X-Kanban-Workspace", required = false) String expectedWorkspace) {
        BoardAccess access = directory.kanbanAccess();
        if (expectedWorkspace != null &&
                !URLDecoder.decode(expectedWorkspace, StandardCharsets.UTF_8).equals(access.workspace().id())) {
            throw new BoardProblem(HttpStatus.CONFLICT, "WORKSPACE_CHANGED",
                    "Your active workspace changed. Reload Kanban before continuing.");
        }
        return access;
    }

    record Progress(int toDo, int inProgress, int done, int overdue, int totalTasks, int completionPercent) {}
    record TaskView(String id, String title, Column column, LocalDate dueDate, String assigneeId, long revision) {
        static TaskView from(SavedTask saved) {
            var task = saved.task();
            return new TaskView(task.id(), task.title(), task.column(), task.dueDate(), task.assigneeId(), saved.revision());
        }
    }
    record BoardView(WorkspaceDirectory.Workspace workspace, String boardId, boolean archived, boolean canEdit,
                     List<TaskView> tasks, Map<Column, Integer> columnLimits,
                     Set<String> overdueTaskIds, Progress progress) {}
    record BoardList(String workspaceId, String defaultBoardId, List<BoardSummary> boards) {}
    record BoardName(String name) {}
    record EditTask(String title, LocalDate dueDate) {}
    record MoveTask(Column column) {}
    record AssignTask(String memberId, String expectedAssigneeId, Long expectedRevision, boolean confirmOverload) {}
    record Limit(Integer limit) {}
    record Problem(String code, String message) {}

    @GetMapping("/boards")
    BoardList listBoards(@ModelAttribute(value = "access", binding = false) BoardAccess access) {
        ensureDefault(access);
        var workspace = access.workspace();
        return new BoardList(workspace.id(), workspace.id(), store.list(workspace.id()));
    }

    @PostMapping("/boards")
    @ResponseStatus(HttpStatus.CREATED)
    BoardSummary createBoard(@ModelAttribute(value = "access", binding = false) BoardAccess access, @RequestBody BoardName input) {
        requireEdit(access);
        return store.create(key(access, UUID.randomUUID().toString()), validateName(input),
                new KanbanBoard(2, Map.of()));
    }

    @PutMapping("/boards/{boardId}")
    BoardSummary renameBoard(@ModelAttribute(value = "access", binding = false) BoardAccess access,
                             @PathVariable String boardId, @RequestBody BoardName input) {
        requireEdit(access);
        return requireBoard(store.rename(key(access, boardId), validateName(input)));
    }

    @PutMapping("/boards/{boardId}/archive")
    BoardSummary archiveBoard(@ModelAttribute(value = "access", binding = false) BoardAccess access, @PathVariable String boardId) {
        requireEdit(access);
        return requireBoard(store.archive(key(access, boardId)));
    }

    @GetMapping({"/board", "/boards/{boardId}"})
    BoardView view(@ModelAttribute(value = "access", binding = false) BoardAccess access, @PathVariable(required = false) String boardId) {
        if (boardId == null || boardId.equals(access.workspace().id())) {
            ensureDefault(access);
        }
        return snapshot(access, requireBoard(store.read(key(access, boardId))));
    }

    @PostMapping({"/board/tasks", "/boards/{boardId}/tasks"})
    @ResponseStatus(HttpStatus.CREATED)
    TaskView create(@ModelAttribute(value = "access", binding = false) BoardAccess access,
                    @PathVariable(required = false) String boardId, @RequestBody EditTask edit) {
        String id = UUID.randomUUID().toString();
        BoardState saved = update(access, boardId, (board, before) -> {
            board.createTask(id, edit.title());
            if (edit.dueDate() != null) {
                board.setDueDate(id, edit.dueDate());
            }
        });
        return TaskView.from(existingTask(saved, id));
    }

    @PutMapping({"/board/tasks/{id}", "/boards/{boardId}/tasks/{id}"})
    BoardView edit(@ModelAttribute(value = "access", binding = false) BoardAccess access,
                   @PathVariable(required = false) String boardId, @PathVariable String id,
                   @RequestBody EditTask edit) {
        return snapshot(access, update(access, boardId, (board, before) -> {
            existingTask(before, id);
            board.renameTask(id, edit.title());
            if (edit.dueDate() == null) {
                board.clearDueDate(id);
            } else {
                board.setDueDate(id, edit.dueDate());
            }
        }));
    }

    @DeleteMapping({"/board/tasks/{id}", "/boards/{boardId}/tasks/{id}"})
    BoardView delete(@ModelAttribute(value = "access", binding = false) BoardAccess access,
                     @PathVariable(required = false) String boardId, @PathVariable String id) {
        return snapshot(access, update(access, boardId, (board, before) -> {
            existingTask(before, id);
            board.deleteTask(id);
        }));
    }

    @PutMapping({"/board/tasks/{id}/column", "/boards/{boardId}/tasks/{id}/column"})
    BoardView move(@ModelAttribute(value = "access", binding = false) BoardAccess access,
                   @PathVariable(required = false) String boardId, @PathVariable String id,
                   @RequestBody MoveTask move) {
        if (move.column() == null) {
            throw new IllegalArgumentException("Choose a column.");
        }
        return snapshot(access, update(access, boardId, (board, before) -> {
            existingTask(before, id);
            if (board.moveTask(id, move.column()) == KanbanBoard.MoveResult.COLUMN_FULL) {
                throw new BoardProblem(HttpStatus.CONFLICT, "COLUMN_FULL",
                        "That column is full. Move a card out or change its limit, then try again.");
            }
        }));
    }

    @PutMapping({"/board/tasks/{id}/assignee", "/boards/{boardId}/tasks/{id}/assignee"})
    BoardView assign(@ModelAttribute(value = "access", binding = false) BoardAccess access,
                     @PathVariable(required = false) String boardId, @PathVariable String id,
                     @RequestBody AssignTask assignment) {
        return snapshot(access, update(access, boardId, (board, before) -> {
            var saved = existingTask(before, id);
            if (!Objects.equals(saved.task().assigneeId(), assignment.expectedAssigneeId())) {
                throw new BoardProblem(HttpStatus.CONFLICT, "ASSIGNMENT_CHANGED",
                        "This card has a newer assignment. Review the current assignee before trying again.");
            }
            if (assignment.expectedRevision() != null && assignment.expectedRevision() != saved.revision()) {
                throw new BoardProblem(HttpStatus.CONFLICT, "ASSIGNMENT_CHANGED",
                        "This card changed while you were editing it. Review it before trying again.");
            }
            if (assignment.memberId() == null) {
                board.unassignTask(id);
            } else if (board.assignTask(id, assignment.memberId(), assignment.confirmOverload())
                    == KanbanBoard.AssignmentResult.CONFIRMATION_REQUIRED) {
                throw new BoardProblem(HttpStatus.CONFLICT, "WORKLOAD_WARNING",
                        "This teammate already has three or more unfinished cards on this board.");
            }
        }));
    }

    @PutMapping({"/board/limits/{column}", "/boards/{boardId}/limits/{column}"})
    BoardView limit(@ModelAttribute(value = "access", binding = false) BoardAccess access,
                    @PathVariable(required = false) String boardId, @PathVariable Column column,
                    @RequestBody Limit limit) {
        return snapshot(access, update(access, boardId, (board, before) -> {
            if (limit.limit() == null) {
                board.clearColumnLimit(column);
            } else {
                board.setColumnLimit(column, limit.limit());
            }
        }));
    }

    private BoardKey key(BoardAccess access, String id) {
        var workspace = access.workspace();
        return new BoardKey(workspace.id(), id == null ? workspace.id() : id);
    }

    private void ensureDefault(BoardAccess access) {
        store.seed(key(access, null), "Kanban Board", () -> new KanbanBoard(2, Map.of()));
    }

    private static void requireEdit(BoardAccess access) {
        if (!access.canEdit()) {
            throw new BoardProblem(HttpStatus.FORBIDDEN, "BOARD_READ_ONLY",
                    "Your workspace access allows viewing Kanban boards only.");
        }
    }

    private static Set<String> memberIds(BoardAccess access) {
        return access.workspace().members().stream()
                .map(WorkspaceDirectory.Member::id)
                .collect(Collectors.toUnmodifiableSet());
    }

    private BoardState update(BoardAccess access, String boardId, BiConsumer<KanbanBoard, BoardState> operation) {
        requireEdit(access);
        if (boardId == null || boardId.equals(access.workspace().id())) {
            ensureDefault(access);
        }
        return requireBoard(store.update(key(access, boardId), memberIds(access),
                KanbanDemoApplication.WORKLOAD_THRESHOLD, operation));
    }

    private static <T> T requireBoard(Optional<T> result) {
        return result.orElseThrow(() -> new BoardProblem(HttpStatus.NOT_FOUND, "BOARD_NOT_FOUND", "This board does not exist."));
    }

    private String validateName(BoardName input) {
        String name = input.name() == null ? "" : input.name().strip();
        if (name.isBlank() || name.length() > 80) {
            throw new IllegalArgumentException("Enter a board name between 1 and 80 characters.");
        }
        return name;
    }

    private BoardView snapshot(BoardAccess access, BoardState state) {
        LocalDate today = LocalDate.now(clock);
        KanbanBoard board = state.restore(memberIds(access), KanbanDemoApplication.WORKLOAD_THRESHOLD);
        var progress = board.progress(today);
        return new BoardView(access.workspace(), state.summary().id(), state.summary().archived(), access.canEdit(),
                state.tasks().stream().map(TaskView::from).toList(), state.limits(), board.overdueTaskIds(today),
                new Progress(progress.toDo(), progress.inProgress(), progress.done(), progress.overdue(),
                        progress.totalTasks(), progress.completionPercent()));
    }

    @ExceptionHandler(AuthRefused.class)
    ResponseEntity<Problem> authProblem(AuthRefused error) {
        var status = switch (error.reason()) {
            case UNAUTHENTICATED, SESSION_EXPIRED -> HttpStatus.UNAUTHORIZED;
            case WORKSPACE_NOT_FOUND -> HttpStatus.CONFLICT;
            default -> HttpStatus.FORBIDDEN;
        };
        return ResponseEntity.status(status).body(new Problem(error.reason().name(), error.getMessage()));
    }

    private static SavedTask existingTask(BoardState state, String id) {
        return state.tasks().stream().filter(saved -> saved.task().id().equals(id)).findFirst()
                .orElseThrow(() -> new BoardProblem(HttpStatus.NOT_FOUND, "TASK_NOT_FOUND", "This card no longer exists."));
    }

    @ExceptionHandler(BoardProblem.class)
    ResponseEntity<Problem> boardProblem(BoardProblem error) {
        return ResponseEntity.status(error.status).body(new Problem(error.code, error.getMessage()));
    }

    @ExceptionHandler(JdbcKanbanStore.ArchivedBoard.class)
    @ResponseStatus(HttpStatus.CONFLICT)
    Problem archived() {
        return new Problem("BOARD_ARCHIVED", "This board is archived and can only be viewed.");
    }

    @ExceptionHandler(CannotAcquireLockException.class)
    @ResponseStatus(HttpStatus.CONFLICT)
    Problem busy() {
        return new Problem("BOARD_BUSY", "The board is busy. Try the change again.");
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

    @ExceptionHandler(IllegalStateException.class)
    @ResponseStatus(HttpStatus.CONFLICT)
    Problem conflict(IllegalStateException error) {
        return new Problem("BOARD_CONFLICT", error.getMessage());
    }

    private static final class BoardProblem extends RuntimeException {
        private final HttpStatus status;
        private final String code;

        BoardProblem(HttpStatus status, String code, String message) {
            super(message);
            this.status = status;
            this.code = code;
        }
    }
}
