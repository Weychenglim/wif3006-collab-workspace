package edu.wif3006.kanban;

import java.time.LocalDate;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

public final class KanbanBoard {
    public enum Column {
        TODO, IN_PROGRESS, DONE
    }

    public enum MoveResult {
        MOVED, ALREADY_IN_COLUMN, COLUMN_FULL
    }

    public enum AssignmentResult {
        ASSIGNED, UNCHANGED, CONFIRMATION_REQUIRED
    }

    public record Task(String id, String title, Column column, LocalDate dueDate, String assigneeId) {}

    public record ProgressSummary(int toDo, int inProgress, int done, int overdue) {
        public int totalTasks() {
            return toDo + inProgress + done;
        }

        public int completionPercent() {
            int total = totalTasks();
            return total == 0 ? 0 : (int) (done * 100L / total);
        }
    }

    private final Map<Column, Integer> columnLimits = new EnumMap<>(Column.class);
    private final Map<String, Task> tasks = new LinkedHashMap<>();
    private final Set<String> memberIds;
    private final int workloadThreshold;
    private boolean archived;

    public KanbanBoard(int inProgressLimit, Map<String, Column> initialColumns) {
        this(inProgressLimit, initialColumns, Set.of(), 3);
    }

    KanbanBoard(int inProgressLimit, Map<String, Column> initialColumns,
                Set<String> memberIds, int workloadThreshold) {
        this(memberIds, workloadThreshold);
        setColumnLimit(Column.IN_PROGRESS, inProgressLimit);
        Map.copyOf(initialColumns).forEach((id, column) -> tasks.put(id, new Task(id, id, column, null, null)));
    }

    private KanbanBoard(Set<String> memberIds, int workloadThreshold) {
        this.memberIds = Set.copyOf(memberIds);
        if (workloadThreshold < 1) {
            throw new IllegalArgumentException("Workload threshold must be at least 1");
        }
        this.workloadThreshold = workloadThreshold;
    }

    public static KanbanBoard restore(List<Task> tasks, Map<Column, Integer> columnLimits, boolean archived,
                                      Set<String> memberIds, int workloadThreshold) {
        KanbanBoard board = new KanbanBoard(memberIds, workloadThreshold);
        columnLimits.forEach(board::setColumnLimit);
        for (Task task : tasks) {
            if (board.tasks.putIfAbsent(task.id(), task) != null) {
                throw new IllegalArgumentException("Duplicate task in saved board: " + task.id());
            }
        }
        board.archived = archived;
        return board;
    }

    public synchronized Task createTask(String taskId, String title) {
        requireActive();
        requireText(taskId, "task ID");
        requireText(title, "task title");
        if (tasks.containsKey(taskId)) {
            throw new IllegalArgumentException("Task already exists: " + taskId);
        }
        if (columnIsFull(Column.TODO)) {
            throw new IllegalStateException("To Do is full");
        }
        Task task = new Task(taskId, title, Column.TODO, null, null);
        tasks.put(taskId, task);
        return task;
    }

    public synchronized Task task(String taskId) {
        Task task = tasks.get(taskId);
        if (task == null) {
            throw new IllegalArgumentException("Unknown task: " + taskId);
        }
        return task;
    }

    public synchronized List<Task> tasks() {
        return List.copyOf(tasks.values());
    }

    public synchronized void renameTask(String taskId, String title) {
        requireActive();
        Task current = task(taskId);
        tasks.put(taskId, new Task(taskId, requireText(title, "task title"),
                current.column(), current.dueDate(), current.assigneeId()));
    }

    public synchronized void deleteTask(String taskId) {
        requireActive();
        task(taskId);
        tasks.remove(taskId);
    }

    public synchronized void setColumnLimit(Column column, int limit) {
        requireActive();
        if (limit < 1) {
            throw new IllegalArgumentException("Column limit must be at least 1");
        }
        columnLimits.put(Objects.requireNonNull(column, "column"), limit);
    }

    public synchronized void clearColumnLimit(Column column) {
        requireActive();
        columnLimits.remove(Objects.requireNonNull(column, "column"));
    }

    public synchronized Map<Column, Integer> columnLimits() {
        return Map.copyOf(columnLimits);
    }

    public synchronized MoveResult moveTask(String taskId, Column destination) {
        requireActive();
        Objects.requireNonNull(destination, "destination");
        Task current = task(taskId);
        if (current.column() == destination) {
            return MoveResult.ALREADY_IN_COLUMN;
        }
        if (columnIsFull(destination)) {
            return MoveResult.COLUMN_FULL;
        }
        tasks.put(taskId, new Task(taskId, current.title(), destination, current.dueDate(), current.assigneeId()));
        return MoveResult.MOVED;
    }

    public synchronized Column columnOf(String taskId) {
        return task(taskId).column();
    }

    public synchronized AssignmentResult assignTask(String taskId, String memberId, boolean confirmOverload) {
        requireActive();
        Task current = task(taskId);
        if (memberId == null || !memberIds.contains(memberId)) {
            throw new IllegalArgumentException("Unknown workspace member: " + memberId);
        }
        if (memberId.equals(current.assigneeId())) {
            return AssignmentResult.UNCHANGED;
        }
        if (!confirmOverload && current.column() != Column.DONE && unfinishedTaskCount(memberId) >= workloadThreshold) {
            return AssignmentResult.CONFIRMATION_REQUIRED;
        }
        tasks.put(taskId, new Task(taskId, current.title(), current.column(), current.dueDate(), memberId));
        return AssignmentResult.ASSIGNED;
    }

    public synchronized void unassignTask(String taskId) {
        requireActive();
        Task current = task(taskId);
        tasks.put(taskId, new Task(taskId, current.title(), current.column(), current.dueDate(), null));
    }

    public synchronized void setDueDate(String taskId, LocalDate dueDate) {
        updateDueDate(taskId, Objects.requireNonNull(dueDate, "dueDate"));
    }

    public synchronized void clearDueDate(String taskId) {
        updateDueDate(taskId, null);
    }

    public synchronized boolean isOverdue(String taskId, LocalDate today) {
        Objects.requireNonNull(today, "today");
        return isOverdue(task(taskId), today);
    }

    public synchronized Set<String> overdueTaskIds(LocalDate today) {
        Objects.requireNonNull(today, "today");
        return tasks.values().stream()
                .filter(task -> isOverdue(task, today))
                .map(Task::id)
                .collect(Collectors.toUnmodifiableSet());
    }

    public synchronized ProgressSummary progress(LocalDate today) {
        Objects.requireNonNull(today, "today");
        int overdue = 0;
        int toDo = 0;
        int inProgress = 0;
        int done = 0;
        for (Task task : tasks.values()) {
            switch (task.column()) {
                case TODO -> toDo++;
                case IN_PROGRESS -> inProgress++;
                case DONE -> done++;
            }
            if (isOverdue(task, today)) {
                overdue++;
            }
        }
        return new ProgressSummary(toDo, inProgress, done, overdue);
    }

    synchronized void archive() {
        archived = true;
    }

    public synchronized boolean isArchived() {
        return archived;
    }

    private void updateDueDate(String taskId, LocalDate dueDate) {
        requireActive();
        Task current = task(taskId);
        tasks.put(taskId, new Task(taskId, current.title(), current.column(), dueDate, current.assigneeId()));
    }

    private static boolean isOverdue(Task task, LocalDate today) {
        return task.column() != Column.DONE && task.dueDate() != null && task.dueDate().isBefore(today);
    }

    private boolean columnIsFull(Column column) {
        Integer limit = columnLimits.get(column);
        return limit != null && tasks.values().stream().filter(task -> task.column() == column).count() >= limit;
    }

    private long unfinishedTaskCount(String memberId) {
        return tasks.values().stream()
                .filter(task -> task.column() != Column.DONE && memberId.equals(task.assigneeId()))
                .count();
    }

    private void requireActive() {
        if (archived) {
            throw new IllegalStateException("Board is archived");
        }
    }

    static String requireText(String value, String name) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(name + " must not be blank");
        }
        return value;
    }
}
