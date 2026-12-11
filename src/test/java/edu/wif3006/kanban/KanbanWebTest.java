package edu.wif3006.kanban;

import edu.wif3006.kanban.web.KanbanDemoApplication;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import static org.hamcrest.Matchers.containsString;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(classes = KanbanDemoApplication.class, properties = "spring.datasource.url=jdbc:h2:mem:kanban-web")
@AutoConfigureMockMvc
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_EACH_TEST_METHOD)
class KanbanWebTest {
    @Autowired MockMvc mvc;

    @Test
    void servesTheBoardAndReportsSampleWorkspaceAndProgress() throws Exception {
        mvc.perform(get("/index.html")).andExpect(status().isOk())
                .andExpect(content().string(containsString("Kanban Task Board")))
                .andExpect(content().string(containsString("id=\"board-select\"")));
        mvc.perform(get("/theme.css")).andExpect(status().isOk())
                .andExpect(content().string(containsString("--ui-accent")));
        mvc.perform(get("/api/board")).andExpect(status().isOk())
                .andExpect(jsonPath("$.workspace.id").value("student-demo"))
                .andExpect(jsonPath("$.workspace.members.length()").value(3))
                .andExpect(jsonPath("$.progress.overdue").value(1))
                .andExpect(jsonPath("$.progress.totalTasks").value(5));
    }

    @Test
    void createsSwitchesAndRenamesBoardsWithoutMixingCards() throws Exception {
        mvc.perform(get("/api/boards")).andExpect(status().isOk())
                .andExpect(jsonPath("$.defaultBoardId").value("student-demo"))
                .andExpect(jsonPath("$.boards.length()").value(1));
        String id = createReviewBoard();
        String path = "/api/boards/" + id;
        mvc.perform(get(path)).andExpect(status().isOk())
                .andExpect(jsonPath("$.boardId").value(id))
                .andExpect(jsonPath("$.archived").value(false))
                .andExpect(jsonPath("$.tasks").isEmpty());
        send(post(path + "/tasks"), """
                {"title":"Second board only","dueDate":"2000-01-01"}
                """).andExpect(status().isCreated());
        send(put(path), """
                {"name":"Design review"}
                """).andExpect(status().isOk()).andExpect(jsonPath("$.name").value("Design review"));
        mvc.perform(get(path)).andExpect(status().isOk())
                .andExpect(jsonPath("$.progress.overdue").value(1))
                .andExpect(jsonPath("$.tasks[0].title").value("Second board only"));
        mvc.perform(get("/api/boards/student-demo")).andExpect(status().isOk())
                .andExpect(jsonPath("$.progress.totalTasks").value(5));
        mvc.perform(get("/api/boards")).andExpect(status().isOk())
                .andExpect(jsonPath("$.boards[1].name").value("Design review"));
    }

    @Test
    void archivedBoardStaysVisibleAndRejectsWritesFromAnOldTab() throws Exception {
        String path = "/api/boards/student-demo";
        mvc.perform(put(path + "/archive")).andExpect(status().isOk())
                .andExpect(jsonPath("$.archived").value(true));
        mvc.perform(put(path + "/archive")).andExpect(status().isOk());
        mvc.perform(get(path)).andExpect(status().isOk())
                .andExpect(jsonPath("$.archived").value(true))
                .andExpect(jsonPath("$.progress.totalTasks").value(5));
        send(put(path), """
                {"name":"Changed"}
                """).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("BOARD_ARCHIVED"));
        send(post(path + "/tasks"), """
                {"title":"Unexpected card"}
                """).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("BOARD_ARCHIVED"));
        send(put(path + "/tasks/report"), """
                {"title":"Changed"}
                """).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("BOARD_ARCHIVED"));
        send(put(path + "/tasks/report/column"), """
                {"column":"DONE"}
                """).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("BOARD_ARCHIVED"));
        send(put(path + "/tasks/report/assignee"), """
                {"memberId":"ben","expectedAssigneeId":"amy","confirmOverload":false}
                """).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("BOARD_ARCHIVED"));
        mvc.perform(delete(path + "/tasks/report")).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("BOARD_ARCHIVED"));
        send(put(path + "/limits/IN_PROGRESS"), """
                {"limit":5}
                """).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("BOARD_ARCHIVED"));
    }

    @Test
    void invalidBoardInputDoesNotCreateOrChangeABoard() throws Exception {
        send(post("/api/boards"), """
                {"name":"   "}
                """).andExpect(status().isBadRequest());
        send(put("/api/boards/student-demo"), """
                {"name":null}
                """).andExpect(status().isBadRequest());
        mvc.perform(get("/api/boards/missing")).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("BOARD_NOT_FOUND"));
        mvc.perform(get("/api/boards")).andExpect(status().isOk())
                .andExpect(jsonPath("$.boards.length()").value(1))
                .andExpect(jsonPath("$.boards[0].name").value("Student project"));
    }

    @Test
    void fullColumnBlocksMoveUntilSpaceOpensAndOverdueCountChanges() throws Exception {
        send(put("/api/board/tasks/recording/column"), """
                {"column":"IN_PROGRESS"}
                """).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("COLUMN_FULL"));
        send(put("/api/board/tasks/report/column"), """
                {"column":"DONE"}
                """).andExpect(status().isOk()).andExpect(jsonPath("$.progress.overdue").value(0));
        send(put("/api/board/tasks/recording/column"), """
                {"column":"IN_PROGRESS"}
                """).andExpect(status().isOk()).andExpect(jsonPath("$.progress.inProgress").value(2));
    }

    @Test
    void taskLifecycleAndBadInputUseTheHttpContract() throws Exception {
        send(post("/api/board/tasks"), """
                {"title":" "}
                """).andExpect(status().isBadRequest());
        send(put("/api/board/tasks/recording/column"), "{}").andExpect(status().isBadRequest());
        send(post("/api/board/tasks"), """
                {"title":"Test captions","dueDate":"2000-01-01"}
                """).andExpect(status().isCreated()).andExpect(jsonPath("$.dueDate").value("2000-01-01"));
        send(put("/api/board/tasks/recording"), """
                {"title":"Record a walkthrough","dueDate":null}
                """).andExpect(status().isOk());
        mvc.perform(delete("/api/board/tasks/recording")).andExpect(status().isOk())
                .andExpect(jsonPath("$.tasks[?(@.id == 'recording')]").isEmpty());
        mvc.perform(delete("/api/board/tasks/recording")).andExpect(status().isNotFound());
    }

    @Test
    void warningCanBeConfirmedAndRejectsAnOutOfDateAssignee() throws Exception {
        String assignAmy = """
                {"memberId":"amy","expectedAssigneeId":null,"confirmOverload":false}
                """;
        send(put("/api/board/tasks/recording/assignee"), assignAmy)
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("WORKLOAD_WARNING"));
        mvc.perform(get("/api/board")).andExpect(status().isOk())
                .andExpect(jsonPath("$.tasks[?(@.id == 'recording' && @.assigneeId == 'amy')]").isEmpty());
        send(put("/api/board/tasks/recording/assignee"), """
                {"memberId":"ben","expectedAssigneeId":null,"confirmOverload":false}
                """).andExpect(status().isOk());
        send(put("/api/board/tasks/recording/assignee"), """
                {"memberId":"amy","expectedAssigneeId":null,"confirmOverload":true}
                """).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("ASSIGNMENT_CHANGED"));
        send(put("/api/board/tasks/recording/assignee"), """
                {"memberId":"amy","expectedAssigneeId":"ben","confirmOverload":false}
                """).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("WORKLOAD_WARNING"));
        send(put("/api/board/tasks/recording/assignee"), """
                {"memberId":"amy","expectedAssigneeId":"ben","confirmOverload":true}
                """).andExpect(status().isOk())
                .andExpect(jsonPath("$.tasks[?(@.id == 'recording')].assigneeId").value(org.hamcrest.Matchers.contains("amy")));
    }

    private ResultActions send(MockHttpServletRequestBuilder request, String body) throws Exception {
        return mvc.perform(request.contentType(APPLICATION_JSON).content(body));
    }

    private String createReviewBoard() throws Exception {
        String json = send(post("/api/boards"), """
                {"name":"Review"}
                """).andExpect(status().isCreated()).andExpect(jsonPath("$.name").value("Review"))
                .andReturn().getResponse().getContentAsString();
        return com.jayway.jsonpath.JsonPath.read(json, "$.id");
    }
}
