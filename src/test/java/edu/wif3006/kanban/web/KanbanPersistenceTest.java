package edu.wif3006.kanban.web;

import com.jayway.jsonpath.JsonPath;
import com.fasterxml.jackson.databind.ObjectMapper;
import edu.wif3006.CollabWorkspaceApplication;
import edu.wif3006.kanban.KanbanBoard;
import edu.wif3006.kanban.KanbanDemoSession;
import edu.wif3006.kanban.web.JdbcKanbanStore.BoardKey;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import static org.hamcrest.Matchers.hasSize;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class KanbanPersistenceTest {
    private static final String DEFAULT_BOARD = "/api/boards/student-demo";
    @TempDir Path directory;
    private final String schema = "kanban_" + UUID.randomUUID().toString().replace("-", "");

    @Test
    void restartKeepsBoardsCardsLimitsAndArchiveAndDoesNotReseed() throws Exception {
        String boardId;
        String taskId;
        try (var instance = start()) {
            MockMvc api = api(instance);
            boardId = idOf(send(api, post("/api/boards"), """
                    {"name":"Delivery"}
                    """).andExpect(status().isCreated()));
            String path = "/api/boards/" + boardId;
            taskId = idOf(send(api, post(path + "/tasks"), """
                    {"title":"Draft","dueDate":"2000-01-03"}
                    """).andExpect(status().isCreated()));
            send(api, put(path + "/tasks/" + taskId), """
                    {"title":"Review slides","dueDate":"2000-01-02"}
                    """).andExpect(status().isOk());
            send(api, put(path + "/tasks/" + taskId + "/assignee"), """
                    {"memberId":"ben","expectedAssigneeId":null}
                    """).andExpect(status().isOk());
            send(api, put(path + "/tasks/" + taskId + "/column"), """
                    {"column":"IN_PROGRESS"}
                    """).andExpect(status().isOk());
            send(api, put(path + "/limits/IN_PROGRESS"), """
                    {"limit":4}
                    """).andExpect(status().isOk());
            send(api, put(path + "/limits/TODO"), """
                    {"limit":3}
                    """).andExpect(status().isOk());
            send(api, put(path + "/limits/TODO"), """
                    {"limit":null}
                    """).andExpect(status().isOk());
            send(api, put(path), """
                    {"name":"Final delivery"}
                    """).andExpect(status().isOk());
            api.perform(put(path + "/archive")).andExpect(status().isOk());
            api.perform(delete(DEFAULT_BOARD + "/tasks/references")).andExpect(status().isOk());
        }
        try (var instance = start()) {
            MockMvc api = api(instance);
            api.perform(get("/api/boards")).andExpect(status().isOk())
                    .andExpect(jsonPath("$.boards.length()").value(2))
                    .andExpect(jsonPath("$.boards[1].name").value("Final delivery"));
            var path = "/api/boards/" + boardId;
            api.perform(get(path)).andExpect(status().isOk())
                    .andExpect(jsonPath("$.archived").value(true))
                    .andExpect(jsonPath("$.tasks[0].id").value(taskId))
                    .andExpect(jsonPath("$.tasks[0].title").value("Review slides"))
                    .andExpect(jsonPath("$.tasks[0].dueDate").value("2000-01-02"))
                    .andExpect(jsonPath("$.tasks[0].column").value("IN_PROGRESS"))
                    .andExpect(jsonPath("$.tasks[0].assigneeId").value("ben"))
                    .andExpect(jsonPath("$.columnLimits.IN_PROGRESS").value(4))
                    .andExpect(jsonPath("$.columnLimits.TODO").doesNotExist())
                    .andExpect(jsonPath("$.progress.overdue").value(1));
            api.perform(get(DEFAULT_BOARD)).andExpect(status().isOk())
                    .andExpect(jsonPath("$.progress.totalTasks").value(4));
            send(api, post(path + "/tasks"), """
                    {"title":"Unexpected change"}
                    """).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("BOARD_ARCHIVED"));
        }
    }

    @Test
    void twoInstancesCannotClaimTheLastSlot() throws Exception {
        try (var first = start(); var second = start()) {
            var api = api(first);
            send(api, put(DEFAULT_BOARD + "/limits/IN_PROGRESS"), """
                    {"limit":3}
                    """).andExpect(status().isOk());
            var result = race(
                    () -> move(api, "recording"),
                    () -> move(api(second), "references"));
            assertEquals(List.of(200, 409), result.stream().sorted().toList());
            api.perform(get(DEFAULT_BOARD)).andExpect(status().isOk())
                    .andExpect(jsonPath("$.progress.inProgress").value(3))
                    .andExpect(jsonPath("$.progress.toDo").value(1));
        }
    }

    @Test
    void twoInstancesRecheckWorkloadBeforeAssigningDifferentCards() throws Exception {
        try (var first = start(); var second = start()) {
            MockMvc api = api(first);
            send(api, put(DEFAULT_BOARD + "/tasks/report/assignee"), assignment(null, "amy", 0, false))
                    .andExpect(status().isOk());
            String extra = idOf(send(api, post(DEFAULT_BOARD + "/tasks"), """
                    {"title":"Extra task"}
                    """).andExpect(status().isCreated()));
            var result = race(
                    () -> assignAmy(api, "recording"),
                    () -> assignAmy(api(second), extra));
            assertEquals(List.of(200, 409), result.stream().sorted().toList());
            api.perform(get(DEFAULT_BOARD)).andExpect(status().isOk())
                    .andExpect(jsonPath("$.tasks[?(@.assigneeId == 'amy')]", hasSize(3)));
        }
    }

    @Test
    void aDatabaseErrorRollsBackEarlierWritesInTheSameOperation() {
        try (var instance = start()) {
            var jdbc = instance.getBean(JdbcTemplate.class);
            jdbc.execute("""
                    ALTER TABLE kanban_task ADD CONSTRAINT test_reject_title CHECK (title <> 'Rejected test value')
                    """);
            var store = instance.getBean(JdbcKanbanStore.class);
            BoardKey key = new BoardKey("student-demo", "student-demo");
            assertThrows(DataIntegrityViolationException.class, () -> store.update(key, Set.of("amy"), 3,
                    (board, before) -> {
                        board.renameTask("report", "This update should roll back");
                        board.createTask("rejected", "Rejected test value");
                    }));
            var saved = store.read(key).orElseThrow();
            assertEquals(5, saved.tasks().size());
            assertEquals("Write the project report", saved.restore(Set.of("amy"), 3).task("report").title());
            assertEquals(0, saved.tasks().stream().filter(task -> task.task().id().equals("report"))
                    .findFirst().orElseThrow().revision());
        }
    }

    @Test
    void workspaceScopingAndConcurrentSeedKeepBoardsSeparate() throws Exception {
        try (var first = start(); var second = start()) {
            var store = first.getBean(JdbcKanbanStore.class);
            var otherStore = second.getBean(JdbcKanbanStore.class);
            BoardKey key = new BoardKey("other-workspace", "student-demo");
            var result = race(() -> seed(store, key), () -> seed(otherStore, key));
            assertEquals(List.of(1, 1), result);
            assertEquals(1, store.list("other-workspace").size());
            assertEquals("Other workspace card", store.read(key).orElseThrow().tasks().get(0).task().id());
            api(first).perform(get(DEFAULT_BOARD)).andExpect(status().isOk())
                    .andExpect(jsonPath("$.progress.totalTasks").value(5));
            api(first).perform(get("/api/boards")).andExpect(status().isOk())
                    .andExpect(jsonPath("$.boards.length()").value(1));
        }
    }

    @Test
    void confirmationIsStaleEvenWhenAssigneeReturnsToTheOriginalValue() throws Exception {
        var path = DEFAULT_BOARD + "/tasks/recording/assignee";
        long originalVersion;
        try (var instance = start()) {
            MockMvc api = api(instance);
            originalVersion = revision(api, "recording");
            send(api, put(path), assignment("amy", null, originalVersion, false))
                    .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("WORKLOAD_WARNING"));
            assertEquals(originalVersion, revision(api, "recording"));
            send(api, put(path), assignment("ben", null, originalVersion, false)).andExpect(status().isOk());
            send(api, put(path), assignment(null, "ben", revision(api, "recording"), false)).andExpect(status().isOk());
        }
        try (var instance = start()) {
            MockMvc api = api(instance);
            send(api, put(path), assignment("amy", null, originalVersion, true))
                    .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("ASSIGNMENT_CHANGED"));
            send(api, put(path), assignment("amy", null, revision(api, "recording"), true))
                    .andExpect(status().isOk());
            assertTrue(revision(api, "recording") > originalVersion);
        }
    }

    private ConfigurableApplicationContext start() {
        String postgresUrl = System.getenv("KANBAN_TEST_POSTGRES_URL");
        var args = new ArrayList<>(List.of("--spring.main.banner-mode=off"));
        if (postgresUrl == null || postgresUrl.isBlank()) {
            args.add("--spring.datasource.url=jdbc:h2:file:" +
                    directory.resolve("kanban").toString().replace('\\', '/') + ";WRITE_DELAY=0");
        } else {
            args.add("--spring.datasource.url=" + postgresUrl + (postgresUrl.contains("?") ? "&" : "?") + "currentSchema=" + schema);
            args.add("--spring.flyway.schemas=" + schema);
        }
        return new SpringApplicationBuilder(CollabWorkspaceApplication.class)
                .web(WebApplicationType.NONE).run(args.toArray(String[]::new));
    }

    private static MockMvc api(ConfigurableApplicationContext instance) throws Exception {
        var converter = new MappingJackson2HttpMessageConverter(instance.getBean(ObjectMapper.class));
        var auth = MockMvcBuilders.standaloneSetup(instance.getBean("authController"))
                .setMessageConverters(converter).build();
        return MockMvcBuilders.standaloneSetup(instance.getBean(BoardController.class))
                .defaultRequest(get("/").cookie(KanbanDemoSession.loginAsDemoOwner(auth)))
                .setMessageConverters(converter)
                .build();
    }

    private static ResultActions send(MockMvc mvc, MockHttpServletRequestBuilder request, String body) throws Exception {
        return mvc.perform(request.contentType(APPLICATION_JSON).content(body));
    }

    private static String idOf(ResultActions response) throws Exception {
        return JsonPath.read(response.andReturn().getResponse().getContentAsString(), "$.id");
    }

    private static long revision(MockMvc mvc, String id) throws Exception {
        String body = mvc.perform(get(DEFAULT_BOARD)).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        List<Number> revisions = JsonPath.read(body, "$.tasks[?(@.id == '" + id + "')].revision");
        assertEquals(1, revisions.size());
        return revisions.get(0).longValue();
    }

    private static String assignment(String member, String expected, long revision, boolean confirm) {
        return """
                {"memberId":%s,"expectedAssigneeId":%s,"expectedRevision":%d,"confirmOverload":%s}
                """.formatted(jsonValue(member), jsonValue(expected), revision, confirm);
    }

    private static String jsonValue(String value) {
        return value == null ? "null" : "\"" + value + "\"";
    }

    private static int move(MockMvc mvc, String task) throws Exception {
        return send(mvc, put(DEFAULT_BOARD + "/tasks/" + task + "/column"), """
                {"column":"IN_PROGRESS"}
                """).andReturn().getResponse().getStatus();
    }

    private static int assignAmy(MockMvc mvc, String task) throws Exception {
        return send(mvc, put(DEFAULT_BOARD + "/tasks/" + task + "/assignee"), assignment("amy", null, 0, false))
                .andReturn().getResponse().getStatus();
    }

    private static int seed(JdbcKanbanStore store, BoardKey key) {
        store.seed(key, "Second workspace", () -> new KanbanBoard(2, Map.of("Other workspace card", KanbanBoard.Column.TODO)));
        return store.read(key).orElseThrow().tasks().size();
    }

    private static List<Integer> race(Callable<Integer> first, Callable<Integer> second) throws Exception {
        var pool = Executors.newFixedThreadPool(2);
        var ready = new CountDownLatch(2);
        var start = new CountDownLatch(1);
        try {
            var results = List.of(first, second).stream().map(action -> pool.submit(() -> {
                ready.countDown();
                assertTrue(start.await(5, TimeUnit.SECONDS));
                return action.call();
            })).toList();
            assertTrue(ready.await(5, TimeUnit.SECONDS));
            start.countDown();
            return List.of(results.get(0).get(10, TimeUnit.SECONDS), results.get(1).get(10, TimeUnit.SECONDS));
        } finally {
            pool.shutdownNow();
        }
    }
}
