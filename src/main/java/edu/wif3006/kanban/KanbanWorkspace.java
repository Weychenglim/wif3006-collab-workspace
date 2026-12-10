package edu.wif3006.kanban;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

public final class KanbanWorkspace {
    public record BoardSummary(String id, String name, boolean archived) {}

    private record BoardEntry(String name, KanbanBoard board) {}

    private final Map<String, BoardEntry> boards = new LinkedHashMap<>();
    private final Set<String> memberIds;
    private final int workloadThreshold;

    public KanbanWorkspace(Set<String> memberIds, int workloadThreshold) {
        if (workloadThreshold < 1) {
            throw new IllegalArgumentException("Workload threshold must be at least 1");
        }
        this.memberIds = Set.copyOf(memberIds);
        this.workloadThreshold = workloadThreshold;
    }

    public synchronized KanbanBoard createBoard(String id, String name, int inProgressLimit) {
        KanbanBoard.requireText(id, "board ID");
        KanbanBoard.requireText(name, "board name");
        if (boards.containsKey(id)) {
            throw new IllegalArgumentException("Board already exists: " + id);
        }
        KanbanBoard board = new KanbanBoard(inProgressLimit, Map.of(), memberIds, workloadThreshold);
        boards.put(id, new BoardEntry(name, board));
        return board;
    }

    public synchronized KanbanBoard board(String id) {
        return boardEntry(id).board();
    }

    public synchronized List<BoardSummary> boards() {
        return boards.entrySet().stream()
                .map(entry -> new BoardSummary(entry.getKey(), entry.getValue().name(),
                        entry.getValue().board().isArchived()))
                .toList();
    }

    public synchronized BoardSummary boardSummary(String id) {
        BoardEntry entry = boardEntry(id);
        return new BoardSummary(id, entry.name(), entry.board().isArchived());
    }

    public synchronized void renameBoard(String id, String name) {
        BoardEntry entry = boardEntry(id);
        if (entry.board().isArchived()) {
            throw new IllegalStateException("Board is archived");
        }
        boards.put(id, new BoardEntry(KanbanBoard.requireText(name, "board name"), entry.board()));
    }

    public synchronized void archiveBoard(String id) {
        boardEntry(id).board().archive();
    }

    private BoardEntry boardEntry(String id) {
        BoardEntry entry = boards.get(id);
        if (entry == null) {
            throw new IllegalArgumentException("Unknown board: " + id);
        }
        return entry;
    }
}
