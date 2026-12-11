package edu.wif3006.kanban;

import static edu.wif3006.kanban.KanbanBoard.AssignmentResult.*;
import static edu.wif3006.kanban.KanbanBoard.Column.*;
import static edu.wif3006.kanban.KanbanBoard.MoveResult.*;
import static org.junit.jupiter.api.Assertions.*;

import java.time.LocalDate;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

class KanbanWorkflowTest {
    private static final LocalDate TODAY = LocalDate.of(2026, 12, 2);
    private final KanbanWorkspace workspace = new KanbanWorkspace(Set.of("amy", "ben"), 1);
    private final KanbanBoard board = workspace.createBoard("project", "Project", 1);

    @Test
    void editsAndArchivesBoardsWhileKeepingBoardsIndependent() {
        KanbanBoard second = workspace.createBoard("other", "Other", 2);
        board.createTask("card", "First");
        second.createTask("card", "Second");
        assertThrows(IllegalArgumentException.class, () -> workspace.createBoard("project", "Duplicate", 2));
        assertThrows(IllegalArgumentException.class, () -> workspace.board("missing"));

        workspace.renameBoard("project", "Renamed");
        assertEquals("Renamed", workspace.boards().get(0).name());
        workspace.archiveBoard("project");
        workspace.archiveBoard("project");

        assertTrue(workspace.boards().get(0).archived());
        assertSame(board, workspace.board("project"));
        assertEquals("First", board.task("card").title());
        assertEquals("Second", second.task("card").title());
        assertThrows(IllegalStateException.class, () -> board.renameTask("card", "Changed"));
        assertThrows(IllegalStateException.class, () -> board.moveTask("card", DONE));
        assertThrows(IllegalStateException.class, () -> board.deleteTask("card"));
        assertThrows(IllegalStateException.class, () -> board.setDueDate("card", TODAY));
        assertThrows(IllegalStateException.class, () -> board.assignTask("card", "amy", true));
        assertThrows(IllegalStateException.class, () -> board.setColumnLimit(TODO, 1));
        assertThrows(IllegalStateException.class, () -> workspace.renameBoard("project", "Changed"));
    }

    @Test
    void deletingAndRecreatingTaskClearsDatesAndAssignees() {
        board.createTask("report", "Draft");
        board.renameTask("report", "Write report");
        board.setDueDate("report", TODAY.minusDays(1));
        assertEquals(ASSIGNED, board.assignTask("report", "amy", false));
        assertEquals("Write report", board.tasks().get(0).title());
        assertEquals(1, board.progress(TODAY).overdue());

        assertThrows(IllegalArgumentException.class, () -> board.createTask("report", "Duplicate"));
        board.deleteTask("report");
        assertTrue(board.tasks().isEmpty());
        assertTrue(board.overdueTaskIds(TODAY).isEmpty());
        assertThrows(IllegalArgumentException.class, () -> board.task("report"));

        board.createTask("report", "New report");
        assertNull(board.task("report").dueDate());
        assertNull(board.task("report").assigneeId());
        assertEquals(ASSIGNED, board.assignTask("report", "amy", false));
    }

    @Test
    void overloadRequiresConfirmationAndPreservesThePreviousAssignee() {
        board.createTask("first", "First");
        board.createTask("second", "Second");
        assertEquals(ASSIGNED, board.assignTask("first", "amy", false));
        assertEquals(ASSIGNED, board.assignTask("second", "ben", false));

        assertEquals(CONFIRMATION_REQUIRED, board.assignTask("second", "amy", false));
        assertEquals("ben", board.task("second").assigneeId());
        assertEquals(ASSIGNED, board.assignTask("second", "amy", true));
        assertEquals("amy", board.task("second").assigneeId());
        assertEquals(UNCHANGED, board.assignTask("second", "amy", false));
        assertThrows(IllegalArgumentException.class, () -> board.assignTask("second", "outsider", true));
    }

    @Test
    void workloadCountsOnlyUnfinishedCardsOnThisBoard() {
        KanbanBoard second = workspace.createBoard("other", "Other", 1);
        second.createTask("other-card", "Other card");
        second.assignTask("other-card", "amy", false);
        board.createTask("first", "First");
        board.createTask("second", "Second");

        assertEquals(ASSIGNED, board.assignTask("first", "amy", false));
        assertEquals(CONFIRMATION_REQUIRED, board.assignTask("second", "amy", false));
        board.moveTask("first", DONE);
        assertEquals(ASSIGNED, board.assignTask("second", "amy", false));
        board.unassignTask("second");
        assertNull(board.task("second").assigneeId());
    }

    @Test
    void columnLimitsApplyToCreationAndMovesAndCanBeRemoved() {
        board.setColumnLimit(TODO, 1);
        var originalLimits = board.columnLimits();
        board.createTask("first", "First");
        assertThrows(IllegalStateException.class, () -> board.createTask("second", "Second"));
        assertEquals(MOVED, board.moveTask("first", IN_PROGRESS));
        board.createTask("second", "Second");
        assertEquals(COLUMN_FULL, board.moveTask("first", TODO));
        assertThrows(IllegalArgumentException.class, () -> board.setColumnLimit(TODO, 0));
        board.clearColumnLimit(TODO);
        assertEquals(Map.of(TODO, 1, IN_PROGRESS, 1), originalLimits);
        assertEquals(Map.of(IN_PROGRESS, 1), board.columnLimits());
        assertEquals(MOVED, board.moveTask("first", TODO));
        assertEquals(2, board.progress(TODAY).toDo());
    }

    @Test
    void loweringLimitLetsExistingCardsDrain() {
        board.setColumnLimit(IN_PROGRESS, 2);
        for (String id : new String[]{"first", "second", "third"}) {
            board.createTask(id, id);
        }
        assertEquals(MOVED, board.moveTask("first", IN_PROGRESS));
        assertEquals(MOVED, board.moveTask("second", IN_PROGRESS));
        board.setColumnLimit(IN_PROGRESS, 1);
        assertEquals(2, board.progress(TODAY).inProgress());
        assertEquals(COLUMN_FULL, board.moveTask("third", IN_PROGRESS));
        board.moveTask("first", DONE);
        assertEquals(COLUMN_FULL, board.moveTask("third", IN_PROGRESS));
        board.moveTask("second", DONE);
        assertEquals(MOVED, board.moveTask("third", IN_PROGRESS));
    }

    @Test
    void concurrentMovesCannotBothTakeTheLastSlot() throws Exception {
        board.createTask("first", "First");
        board.createTask("second", "Second");
        var pool = Executors.newFixedThreadPool(2);
        var ready = new CountDownLatch(2);
        var start = new CountDownLatch(1);
        try {
            var first = pool.submit(() -> {
                ready.countDown();
                start.await();
                return board.moveTask("first", IN_PROGRESS);
            });
            var second = pool.submit(() -> {
                ready.countDown();
                start.await();
                return board.moveTask("second", IN_PROGRESS);
            });
            assertTrue(ready.await(5, TimeUnit.SECONDS));
            start.countDown();
            assertEquals(Set.of(MOVED, COLUMN_FULL),
                    Set.of(first.get(5, TimeUnit.SECONDS), second.get(5, TimeUnit.SECONDS)));
            assertEquals(1, board.progress(TODAY).inProgress());
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void concurrentAssignmentsRecheckWorkloadBeforeSaving() throws Exception {
        board.createTask("first", "First");
        board.createTask("second", "Second");
        var pool = Executors.newFixedThreadPool(2);
        var start = new CountDownLatch(1);
        try {
            var first = pool.submit(() -> {
                start.await();
                return board.assignTask("first", "amy", false);
            });
            var second = pool.submit(() -> {
                start.await();
                return board.assignTask("second", "amy", false);
            });
            start.countDown();
            assertEquals(Set.of(ASSIGNED, CONFIRMATION_REQUIRED),
                    Set.of(first.get(5, TimeUnit.SECONDS), second.get(5, TimeUnit.SECONDS)));
            assertEquals(1L, board.tasks().stream().filter(task -> "amy".equals(task.assigneeId())).count());
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void completesAProjectAndKeepsItsSummaryAfterArchiving() {
        board.createTask("report", "Write report");
        board.createTask("slides", "Make slides");
        board.setDueDate("report", TODAY.minusDays(1));
        board.assignTask("report", "amy", false);
        assertEquals(CONFIRMATION_REQUIRED, board.assignTask("slides", "amy", false));

        board.moveTask("report", IN_PROGRESS);
        assertEquals(COLUMN_FULL, board.moveTask("slides", IN_PROGRESS));
        assertEquals(new KanbanBoard.ProgressSummary(1, 1, 0, 1), board.progress(TODAY));
        board.moveTask("report", DONE);
        assertEquals(ASSIGNED, board.assignTask("slides", "amy", false));
        assertEquals(MOVED, board.moveTask("slides", IN_PROGRESS));
        board.moveTask("slides", DONE);
        workspace.archiveBoard("project");

        assertEquals(new KanbanBoard.ProgressSummary(0, 0, 2, 0), board.progress(TODAY));
        assertEquals(100, board.progress(TODAY).completionPercent());
    }

    @Test
    void invalidBoardAndTaskDetailsLeaveWorkspaceUnchanged() {
        assertThrows(IllegalArgumentException.class, () -> new KanbanWorkspace(Set.of("amy"), 0));
        assertThrows(IllegalArgumentException.class, () -> workspace.createBoard(" ", "Other", 1));
        assertThrows(IllegalArgumentException.class, () -> workspace.createBoard("other", " ", 1));
        assertThrows(IllegalArgumentException.class, () -> workspace.createBoard("other", "Other", 0));
        assertThrows(IllegalArgumentException.class, () -> board.createTask(" ", "First"));
        assertThrows(IllegalArgumentException.class, () -> board.createTask("first", " "));
        assertEquals(1, workspace.boards().size());
        assertEquals(0, board.progress(TODAY).totalTasks());
    }
}
