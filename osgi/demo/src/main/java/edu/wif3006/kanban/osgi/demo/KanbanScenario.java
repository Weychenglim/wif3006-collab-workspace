package edu.wif3006.kanban.osgi.demo;

import edu.wif3006.kanban.osgi.KanbanService;
import java.time.LocalDate;
import java.util.Objects;
import java.util.Set;

import static edu.wif3006.kanban.KanbanBoard.AssignmentResult.ASSIGNED;
import static edu.wif3006.kanban.KanbanBoard.AssignmentResult.CONFIRMATION_REQUIRED;
import static edu.wif3006.kanban.KanbanBoard.Column.DONE;
import static edu.wif3006.kanban.KanbanBoard.Column.IN_PROGRESS;
import static edu.wif3006.kanban.KanbanBoard.Column.TODO;
import static edu.wif3006.kanban.KanbanBoard.MoveResult.COLUMN_FULL;
import static edu.wif3006.kanban.KanbanBoard.MoveResult.MOVED;

record KanbanScenario(int wipLimit, int workloadThreshold) {
    String run(KanbanService service) {
        var workspace = service.createWorkspace(Set.of("amy", "ben"), workloadThreshold);
        var board = workspace.createBoard("project", "Student project", wipLimit);
        workspace.renameBoard("project", "Demo delivery");
        expect("Demo delivery", workspace.boards().get(0).name(), "rename board");
        expect(board, workspace.board("project"), "look up board");
        expect(wipLimit, board.columnLimits().get(IN_PROGRESS), "read column limit");

        board.createTask("scratch", "Draft notes");
        board.renameTask("scratch", "Review notes");
        expect("Review notes", board.task("scratch").title(), "edit card title");
        board.deleteTask("scratch");
        expect(0, board.tasks().size(), "delete card");

        int existingTasks = Math.max(wipLimit, workloadThreshold);
        for (int i = 0; i < existingTasks; i++) {
            String id = "project-task-" + i;
            board.createTask(id, i == 0 ? "Write the project report" : "Prepare demo material " + i);
            if (i < workloadThreshold) {
                expect(ASSIGNED, board.assignTask(id, "amy", false), "assign sample work");
            }
            if (i < wipLimit) {
                expect(MOVED, board.moveTask(id, IN_PROGRESS), "fill In Progress");
            }
        }
        board.createTask("recording", "Record the demo");
        expect(COLUMN_FULL, board.moveTask("recording", IN_PROGRESS), "block full column");
        expect(TODO, board.columnOf("recording"), "keep blocked card in To Do");

        expect(ASSIGNED, board.assignTask("recording", "ben", false), "initial assignee");
        expect(CONFIRMATION_REQUIRED, board.assignTask("recording", "amy", false), "warn on workload");
        expect("ben", board.task("recording").assigneeId(), "preserve current assignee");
        expect(ASSIGNED, board.assignTask("recording", "amy", true), "confirm warning");
        expect("amy", board.task("recording").assigneeId(), "save confirmed assignee");

        var today = LocalDate.of(2026, 12, 10);
        String report = "project-task-0";
        board.setDueDate(report, today.minusDays(1));
        var before = board.progress(today);
        expect(Set.of(report), board.overdueTaskIds(today), "find overdue card");
        expect(1, before.overdue(), "count overdue card");
        expect(0, before.completionPercent(), "initial completion");
        expect(MOVED, board.moveTask(report, DONE), "complete the report");
        expect(Set.of(), board.overdueTaskIds(today), "clear completed card from overdue");
        expect(MOVED, board.moveTask("recording", IN_PROGRESS), "retry after a slot opens");
        var after = board.progress(today);
        expect(0, after.overdue(), "refresh overdue count");
        expect(100 / (existingTasks + 1), after.completionPercent(), "refresh progress");

        workspace.archiveBoard("project");
        expect(true, workspace.boards().get(0).archived(), "archive board");
        expect(after, board.progress(today), "retain archived progress");

        return String.join(System.lineSeparator(),
                "Kanban OSGi demo",
                "In Progress limit " + wipLimit + ", workload threshold " + workloadThreshold,
                "Board created, renamed, listed and archived",
                "Card created, renamed and deleted",
                "Full column blocked the move; retry succeeded",
                "Workload warning preserved the assignee; confirmation saved",
                "Overdue cards " + before.overdue() + " -> " + after.overdue(),
                "Completion " + before.completionPercent() + "% -> " + after.completionPercent() + "%");
    }

    private static void expect(Object expected, Object actual, String action) {
        if (!Objects.equals(expected, actual)) {
            throw new IllegalStateException(action + " expected " + expected + " but was " + actual);
        }
    }
}
