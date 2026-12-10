package edu.wif3006.kanban.web;

import edu.wif3006.kanban.KanbanBoard;
import edu.wif3006.kanban.KanbanBoard.Column;
import edu.wif3006.kanban.KanbanBoard.Task;
import edu.wif3006.kanban.KanbanWorkspace;
import edu.wif3006.kanban.KanbanWorkspace.BoardSummary;
import java.time.Clock;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api")
class BoardController {
    private final KanbanWorkspace boards;
    private final WorkspaceDirectory.Workspace workspace;
    private final Clock clock;

    BoardController(KanbanDemoApplication.DemoWorkspace demo, Clock clock) {
        this.boards = demo.boards();
        this.workspace = demo.identity();
        this.clock = clock;
    }

    record Progress(int toDo, int inProgress, int done, int overdue, int totalTasks, int completionPercent) {}
    record BoardView(WorkspaceDirectory.Workspace workspace, String boardId, boolean archived,
                     List<Task> tasks, Map<Column, Integer> columnLimits,
                     Set<String> overdueTaskIds, Progress progress) {}
    record BoardList(String defaultBoardId, List<BoardSummary> boards) {}
    record BoardName(String name) {}
    record EditTask(String title, LocalDate dueDate) {}
    record MoveTask(Column column) {}
    record AssignTask(String memberId, String expectedAssigneeId, boolean confirmOverload) {}
    record Limit(Integer limit) {}
    record Problem(String code, String message) {}

    @GetMapping("/boards")
    BoardList listBoards() {
        return new BoardList(workspace.id(), boards.boards());
    }

    @PostMapping("/boards")
    @ResponseStatus(HttpStatus.CREATED)
    BoardSummary createBoard(@RequestBody BoardName input) {
        String id = UUID.randomUUID().toString();
        boards.createBoard(id, validateName(input), 2);
        return boards.boardSummary(id);
    }

    @PutMapping("/boards/{boardId}")
    BoardSummary renameBoard(@PathVariable String boardId, @RequestBody BoardName input) {
        synchronized (boards) {
            requireWritable(existingBoard(boardId));
            boards.renameBoard(boardId, validateName(input));
            return boards.boardSummary(boardId);
        }
    }

    @PutMapping("/boards/{boardId}/archive")
    BoardSummary archiveBoard(@PathVariable String boardId) {
        synchronized (boards) {
            existingBoard(boardId);
            boards.archiveBoard(boardId);
            return boards.boardSummary(boardId);
        }
    }

    @GetMapping({"/board", "/boards/{boardId}"})
    BoardView view(@PathVariable(required = false) String boardId) {
        String id = selectedId(boardId);
        KanbanBoard board = existingBoard(id);
        synchronized (board) {
            return snapshot(id, board);
        }
    }

    @PostMapping({"/board/tasks", "/boards/{boardId}/tasks"})
    @ResponseStatus(HttpStatus.CREATED)
    Task create(@PathVariable(required = false) String boardId, @RequestBody EditTask edit) {
        KanbanBoard board = existingBoard(selectedId(boardId));
        synchronized (board) {
            requireWritable(board);
            var id = UUID.randomUUID().toString();
            board.createTask(id, edit.title());
            if (edit.dueDate() != null) {
                board.setDueDate(id, edit.dueDate());
            }
            return board.task(id);
        }
    }

    @PutMapping({"/board/tasks/{id}", "/boards/{boardId}/tasks/{id}"})
    BoardView edit(@PathVariable(required = false) String boardId, @PathVariable String id,
                   @RequestBody EditTask edit) {
        String selected = selectedId(boardId);
        KanbanBoard board = existingBoard(selected);
        synchronized (board) {
            requireWritable(board);
            existingTask(board, id);
            board.renameTask(id, edit.title());
            if (edit.dueDate() == null) {
                board.clearDueDate(id);
            } else {
                board.setDueDate(id, edit.dueDate());
            }
            return snapshot(selected, board);
        }
    }

    @DeleteMapping({"/board/tasks/{id}", "/boards/{boardId}/tasks/{id}"})
    BoardView delete(@PathVariable(required = false) String boardId, @PathVariable String id) {
        String selected = selectedId(boardId);
        KanbanBoard board = existingBoard(selected);
        synchronized (board) {
            requireWritable(board);
            existingTask(board, id);
            board.deleteTask(id);
            return snapshot(selected, board);
        }
    }

    @PutMapping({"/board/tasks/{id}/column", "/boards/{boardId}/tasks/{id}/column"})
    BoardView move(@PathVariable(required = false) String boardId, @PathVariable String id,
                   @RequestBody MoveTask move) {
        if (move.column() == null) {
            throw new IllegalArgumentException("Choose a column.");
        }
        String selected = selectedId(boardId);
        KanbanBoard board = existingBoard(selected);
        synchronized (board) {
            requireWritable(board);
            existingTask(board, id);
            if (board.moveTask(id, move.column()) == KanbanBoard.MoveResult.COLUMN_FULL) {
                throw new BoardProblem(HttpStatus.CONFLICT, "COLUMN_FULL",
                        "That column is full. Move a card out or change its limit, then try again.");
            }
            return snapshot(selected, board);
        }
    }

    @PutMapping({"/board/tasks/{id}/assignee", "/boards/{boardId}/tasks/{id}/assignee"})
    BoardView assign(@PathVariable(required = false) String boardId, @PathVariable String id,
                     @RequestBody AssignTask assignment) {
        String selected = selectedId(boardId);
        KanbanBoard board = existingBoard(selected);
        synchronized (board) {
            requireWritable(board);
            var task = existingTask(board, id);
            if (!Objects.equals(task.assigneeId(), assignment.expectedAssigneeId())) {
                throw new BoardProblem(HttpStatus.CONFLICT, "ASSIGNMENT_CHANGED",
                        "This card has a newer assignment. Review the current assignee before trying again.");
            }
            if (assignment.memberId() == null) {
                board.unassignTask(id);
            } else if (board.assignTask(id, assignment.memberId(), assignment.confirmOverload())
                    == KanbanBoard.AssignmentResult.CONFIRMATION_REQUIRED) {
                throw new BoardProblem(HttpStatus.CONFLICT, "WORKLOAD_WARNING",
                        "This teammate already has three or more unfinished cards on this board.");
            }
            return snapshot(selected, board);
        }
    }

    @PutMapping({"/board/limits/{column}", "/boards/{boardId}/limits/{column}"})
    BoardView limit(@PathVariable(required = false) String boardId, @PathVariable Column column,
                    @RequestBody Limit limit) {
        String selected = selectedId(boardId);
        KanbanBoard board = existingBoard(selected);
        synchronized (board) {
            requireWritable(board);
            if (limit.limit() == null) {
                board.clearColumnLimit(column);
            } else {
                board.setColumnLimit(column, limit.limit());
            }
            return snapshot(selected, board);
        }
    }

    private String selectedId(String id) {
        return id == null ? workspace.id() : id;
    }

    private KanbanBoard existingBoard(String id) {
        try {
            return boards.board(id);
        } catch (IllegalArgumentException error) {
            throw new BoardProblem(HttpStatus.NOT_FOUND, "BOARD_NOT_FOUND", "This board does not exist.");
        }
    }

    private static void requireWritable(KanbanBoard board) {
        if (board.isArchived()) {
            throw new BoardProblem(HttpStatus.CONFLICT, "BOARD_ARCHIVED", "This board is archived and can only be viewed.");
        }
    }

    private String validateName(BoardName input) {
        String name = input.name() == null ? "" : input.name().strip();
        if (name.isBlank() || name.length() > 80) {
            throw new IllegalArgumentException("Enter a board name between 1 and 80 characters.");
        }
        return name;
    }

    private BoardView snapshot(String id, KanbanBoard board) {
        var today = LocalDate.now(clock);
        var progress = board.progress(today);
        return new BoardView(workspace, id, board.isArchived(), board.tasks(), board.columnLimits(),
                board.overdueTaskIds(today), new Progress(progress.toDo(), progress.inProgress(),
                progress.done(), progress.overdue(), progress.totalTasks(), progress.completionPercent()));
    }

    private Task existingTask(KanbanBoard board, String id) {
        try {
            return board.task(id);
        } catch (IllegalArgumentException error) {
            throw new BoardProblem(HttpStatus.NOT_FOUND, "TASK_NOT_FOUND", "This card no longer exists.");
        }
    }

    @ExceptionHandler(BoardProblem.class)
    ResponseEntity<Problem> boardProblem(BoardProblem error) {
        return ResponseEntity.status(error.status).body(new Problem(error.code, error.getMessage()));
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
