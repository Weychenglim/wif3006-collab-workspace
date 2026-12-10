package edu.wif3006.kanban;

import static edu.wif3006.kanban.KanbanBoard.Column.DONE;
import static edu.wif3006.kanban.KanbanBoard.Column.IN_PROGRESS;
import static edu.wif3006.kanban.KanbanBoard.Column.TODO;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.LocalDate;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

class KanbanOverdueTest {
    private static final LocalDate TODAY = LocalDate.of(2026, 12, 2);

    private final KanbanBoard board = new KanbanBoard(2, Map.of(
            "report", IN_PROGRESS,
            "slides", TODO,
            "recording", DONE));

    @Test
    void unfinishedTaskBecomesOverdueTheDayAfterItsDueDate() {
        board.setDueDate("report", TODAY);

        assertFalse(board.isOverdue("report", TODAY.minusDays(1)));
        assertFalse(board.isOverdue("report", TODAY));
        assertTrue(board.isOverdue("report", TODAY.plusDays(1)));
        assertEquals(IN_PROGRESS, board.columnOf("report"));
    }

    @Test
    void taskWithoutDueDateIsNeverFlagged() {
        assertFalse(board.isOverdue("slides", TODAY));
    }

    @Test
    void completingAndReopeningUsesTheCurrentStatus() {
        board.setDueDate("report", TODAY.minusDays(1));

        board.moveTask("report", DONE);
        assertFalse(board.isOverdue("report", TODAY));

        board.moveTask("report", TODO);
        assertTrue(board.isOverdue("report", TODAY));
    }

    @Test
    void reschedulingAndClearingDueDatesRefreshesTheFlag() {
        board.setDueDate("report", TODAY.minusDays(1));
        assertTrue(board.isOverdue("report", TODAY));

        board.setDueDate("report", TODAY.plusDays(1));
        assertFalse(board.isOverdue("report", TODAY));

        board.setDueDate("report", TODAY.minusDays(1));
        board.clearDueDate("report");
        assertFalse(board.isOverdue("report", TODAY));
    }

    @Test
    void overdueFilterReturnsOnlyUnfinishedPastDueTasks() {
        board.setDueDate("report", TODAY.minusDays(1));
        board.setDueDate("slides", TODAY);
        board.setDueDate("recording", TODAY.minusDays(1));

        assertEquals(Set.of("report"), board.overdueTaskIds(TODAY));
    }

    @Test
    void unknownTasksCannotBeFlaggedOrGivenADeadline() {
        assertThrows(IllegalArgumentException.class, () -> board.setDueDate("unknown", TODAY));
        assertThrows(IllegalArgumentException.class, () -> board.clearDueDate("unknown"));
        assertThrows(IllegalArgumentException.class, () -> board.isOverdue("unknown", TODAY));
    }
}
