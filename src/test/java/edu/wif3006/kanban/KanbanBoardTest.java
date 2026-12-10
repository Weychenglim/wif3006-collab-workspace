package edu.wif3006.kanban;

import static edu.wif3006.kanban.KanbanBoard.Column.DONE;
import static edu.wif3006.kanban.KanbanBoard.Column.IN_PROGRESS;
import static edu.wif3006.kanban.KanbanBoard.Column.TODO;
import static edu.wif3006.kanban.KanbanBoard.MoveResult.ALREADY_IN_COLUMN;
import static edu.wif3006.kanban.KanbanBoard.MoveResult.COLUMN_FULL;
import static edu.wif3006.kanban.KanbanBoard.MoveResult.MOVED;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.Map;
import org.junit.jupiter.api.Test;

class KanbanBoardTest {
    private final KanbanBoard board = new KanbanBoard(2, Map.of(
            "report", TODO,
            "slides", TODO,
            "recording", TODO));

    @Test
    void movesTaskWhenThereIsSpace() {
        assertEquals(MOVED, board.moveTask("report", IN_PROGRESS));
        assertEquals(IN_PROGRESS, board.columnOf("report"));
    }

    @Test
    void keepsTaskInItsOriginalColumnWhenInProgressIsFull() {
        fillInProgress();

        assertEquals(COLUMN_FULL, board.moveTask("recording", IN_PROGRESS));
        assertEquals(TODO, board.columnOf("recording"));
    }

    @Test
    void retrySucceedsAfterAnotherTaskIsCompleted() {
        fillInProgress();
        assertEquals(COLUMN_FULL, board.moveTask("recording", IN_PROGRESS));

        assertEquals(MOVED, board.moveTask("report", DONE));
        assertEquals(MOVED, board.moveTask("recording", IN_PROGRESS));
        assertEquals(IN_PROGRESS, board.columnOf("recording"));
    }

    @Test
    void repeatingAMoveIntoTheSameFullColumnIsHarmless() {
        fillInProgress();

        assertEquals(ALREADY_IN_COLUMN, board.moveTask("report", IN_PROGRESS));
        assertEquals(IN_PROGRESS, board.columnOf("report"));
    }

    @Test
    void rejectsUnknownTaskWithoutAddingItToTheBoard() {
        assertThrows(IllegalArgumentException.class, () -> board.moveTask("unknown", IN_PROGRESS));
        assertThrows(IllegalArgumentException.class, () -> board.columnOf("unknown"));
    }

    private void fillInProgress() {
        board.moveTask("report", IN_PROGRESS);
        board.moveTask("slides", IN_PROGRESS);
    }
}
