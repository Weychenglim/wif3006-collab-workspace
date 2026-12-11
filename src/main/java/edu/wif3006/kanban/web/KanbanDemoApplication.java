package edu.wif3006.kanban.web;

import edu.wif3006.kanban.KanbanBoard;
import edu.wif3006.kanban.KanbanWorkspace;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.stream.Collectors;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.sql.init.dependency.DependsOnDatabaseInitialization;
import org.springframework.context.annotation.Bean;

import static edu.wif3006.kanban.KanbanBoard.Column.DONE;
import static edu.wif3006.kanban.KanbanBoard.Column.IN_PROGRESS;

@SpringBootApplication
public class KanbanDemoApplication {
    static final int WORKLOAD_THRESHOLD = 3;
    public static void main(String[] args) {
        SpringApplication.run(KanbanDemoApplication.class, args);
    }

    @Bean
    @ConditionalOnMissingBean(WorkspaceDirectory.class)
    WorkspaceDirectory demoDirectory() {
        var amy = new WorkspaceDirectory.Member("amy", "Amy Tan");
        var sample = new WorkspaceDirectory.Workspace("student-demo", "Student project",
                amy, "Demo coordinator", List.of(amy,
                new WorkspaceDirectory.Member("ben", "Ben Lee"),
                new WorkspaceDirectory.Member("cam", "Cam Patel")));
        return () -> sample;
    }

    @Bean
    Clock boardClock() {
        return Clock.system(ZoneId.of("Asia/Kuala_Lumpur"));
    }

    @Bean
    @DependsOnDatabaseInitialization
    WorkspaceDirectory.Workspace demoWorkspace(WorkspaceDirectory directory, Clock boardClock, JdbcKanbanStore store) {
        var workspace = directory.currentWorkspace();
        store.seed(new JdbcKanbanStore.BoardKey(workspace.id(), workspace.id()), workspace.name(),
                () -> sampleBoard(workspace, boardClock));
        return workspace;
    }

    private KanbanBoard sampleBoard(WorkspaceDirectory.Workspace workspace, Clock boardClock) {
        var memberIds = workspace.members().stream()
                .map(WorkspaceDirectory.Member::id)
                .collect(Collectors.toUnmodifiableSet());
        var boards = new KanbanWorkspace(memberIds, WORKLOAD_THRESHOLD);
        var board = boards.createBoard(workspace.id(), workspace.name(), 2);
        board.createTask("recording", "Record the walkthrough");
        board.createTask("references", "Check references");
        board.createTask("report", "Write the project report");
        board.createTask("slides", "Prepare presentation slides");
        board.createTask("outline", "Agree on the demo outline");
        var today = LocalDate.now(boardClock);
        board.setDueDate("report", today.minusDays(1));
        board.setDueDate("recording", today.plusDays(2));
        board.assignTask("report", workspace.currentUser().id(), false);
        board.assignTask("references", workspace.currentUser().id(), false);
        board.assignTask("slides", workspace.currentUser().id(), false);
        board.moveTask("report", IN_PROGRESS);
        board.moveTask("slides", IN_PROGRESS);
        board.moveTask("outline", DONE);
        return board;
    }
}
