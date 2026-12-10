package edu.wif3006.kanban;

import static edu.wif3006.kanban.KanbanBoard.Column.DONE;
import static edu.wif3006.kanban.KanbanBoard.Column.IN_PROGRESS;
import static edu.wif3006.kanban.KanbanBoard.Column.TODO;
import static edu.wif3006.kanban.KanbanBoard.MoveResult.COLUMN_FULL;
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.time.LocalDate;
import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;

class KanbanProgressTest {
    private static final LocalDate TODAY = LocalDate.of(2026, 12, 2);

    @Test
    void countsOverdueCardsWithinTheirColumns() {
        KanbanBoard board = new KanbanBoard(2, Map.of(
                "report", TODO, "slides", IN_PROGRESS, "recording", DONE));
        board.setDueDate("slides", TODAY.minusDays(1));
        board.setDueDate("report", TODAY);
        board.setDueDate("recording", TODAY.minusDays(1));

        var progress = board.progress(TODAY);
        assertEquals(1, progress.toDo());
        assertEquals(1, progress.inProgress());
        assertEquals(1, progress.done());
        assertEquals(1, progress.overdue());
        assertEquals(3, progress.totalTasks());
        assertEquals(33, progress.completionPercent());
    }

    @Test
    void emptyBoardHasZeroTasksAndZeroPercentComplete() {
        var progress = new KanbanBoard(2, Map.of()).progress(TODAY);

        assertEquals(0, progress.totalTasks());
        assertEquals(0, progress.overdue());
        assertEquals(0, progress.completionPercent());
    }

    @Test
    void onlyFullyCompletedBoardReachesOneHundredPercent() {
        var tasks = new HashMap<String, KanbanBoard.Column>();
        tasks.put("last-task", TODO);
        for (int i = 0; i < 200; i++) {
            tasks.put("finished-" + i, DONE);
        }
        KanbanBoard board = new KanbanBoard(2, tasks);
        assertEquals(99, board.progress(TODAY).completionPercent());

        board.moveTask("last-task", DONE);
        assertEquals(100, board.progress(TODAY).completionPercent());
    }

    @Test
    void refreshReflectsChangesAndKeepsEarlierSummaryIntact() {
        KanbanBoard board = new KanbanBoard(2, Map.of("report", IN_PROGRESS));
        board.setDueDate("report", TODAY);
        var earlier = board.progress(TODAY);

        assertEquals(1, board.progress(TODAY.plusDays(1)).overdue());
        board.moveTask("report", DONE);
        var afterMove = board.progress(TODAY.plusDays(1));
        assertEquals(1, afterMove.done());
        assertEquals(0, afterMove.overdue());
        assertEquals(1, earlier.inProgress());
    }

    @Test
    void rejectedMoveLeavesProgressUnchanged() {
        KanbanBoard board = new KanbanBoard(1, Map.of("report", IN_PROGRESS, "slides", TODO));
        var before = board.progress(TODAY);

        assertEquals(COLUMN_FULL, board.moveTask("slides", IN_PROGRESS));
        assertEquals(before, board.progress(TODAY));
    }
}
