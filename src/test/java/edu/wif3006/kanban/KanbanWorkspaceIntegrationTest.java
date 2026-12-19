package edu.wif3006.kanban;

import com.jayway.jsonpath.JsonPath;
import edu.wif3006.CollabWorkspaceApplication;
import jakarta.servlet.http.Cookie;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(classes = CollabWorkspaceApplication.class, properties = "spring.datasource.url=jdbc:h2:mem:kanban-workspaces")
@AutoConfigureMockMvc
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_EACH_TEST_METHOD)
class KanbanWorkspaceIntegrationTest {
    @Autowired MockMvc mvc;

    @Test
    void followsSessionAndScopesBoardListsCardAssignmentsAndStaleTabWrites() throws Exception {
        var owner = register("owner");
        var teammate = register("teammate");
        createWorkspace(owner, "alpha");
        addMember(owner, teammate, "alpha", "MEMBER");
        as(owner, get("/api/board")).andExpect(status().isOk())
                .andExpect(jsonPath("$.workspace.id").value("alpha"))
                .andExpect(jsonPath("$.workspace.currentUser.id").value(owner.id()))
                .andExpect(jsonPath("$.workspace.members.length()").value(2))
                .andExpect(jsonPath("$.tasks").isEmpty());

        String board = JsonPath.read(as(owner, json(post("/api/boards"), """
                {"name":"Alpha review"}
                """)).andExpect(status().isCreated()).andReturn().getResponse().getContentAsString(), "$.id");
        String path = "/api/boards/" + board;
        String task = JsonPath.read(as(owner, json(post(path + "/tasks"), """
                {"title":"Review only in Alpha"}
                """)).andExpect(status().isCreated()).andReturn().getResponse().getContentAsString(), "$.id");
        as(owner, json(put(path + "/tasks/" + task + "/assignee"), """
                {"memberId":"%s","expectedRevision":0}
                """.formatted(teammate.id())))
                .andExpect(status().isOk()).andExpect(jsonPath("$.tasks[0].assigneeId").value(teammate.id()));

        createWorkspace(owner, "beta");
        as(owner, get("/api/boards")).andExpect(status().isOk())
                .andExpect(jsonPath("$.workspaceId").value("beta"))
                .andExpect(jsonPath("$.boards.length()").value(1));
        as(owner, get(path)).andExpect(status().isNotFound());
        as(owner, json(post("/api/boards"), """
                {"name":"Stale tab"}
                """).header("X-Kanban-Workspace", "alpha"))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("WORKSPACE_CHANGED"));
        as(owner, get("/api/boards")).andExpect(jsonPath("$.boards.length()").value(1));

        as(teammate, post("/api/workspaces/alpha/switch")).andExpect(status().isOk());
        as(teammate, get(path).header("X-Demo-User", "amy")).andExpect(status().isOk())
                .andExpect(jsonPath("$.workspace.currentUser.id").value(teammate.id()))
                .andExpect(jsonPath("$.workspace.role").value("MEMBER"))
                .andExpect(jsonPath("$.canEdit").value(true))
                .andExpect(jsonPath("$.tasks[0].title").value("Review only in Alpha"));
        as(teammate, json(put(path + "/tasks/" + task + "/assignee"), """
                {"memberId":"amy","expectedAssigneeId":"%s"}
                """.formatted(teammate.id())))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_INPUT"));
        as(teammate, post("/api/workspaces/beta/switch")).andExpect(status().isForbidden());
        as(owner, post("/api/workspaces/alpha/switch")).andExpect(status().isOk());
        as(owner, get(path)).andExpect(status().isOk())
                .andExpect(jsonPath("$.tasks[0].assigneeId").value(teammate.id()));
        as(owner, delete("/api/workspaces/alpha/members/" + teammate.id())).andExpect(status().isOk());
        as(teammate, get(path)).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("WORKSPACE_NOT_FOUND"));
    }

    @Test
    void guestCanReadAndAllBoardMutationsEnforceRoleChanges() throws Exception {
        var owner = register("editor");
        var teammate = register("reader");
        createWorkspace(owner, "project");
        addMember(owner, teammate, "project", "MEMBER");
        as(teammate, post("/api/workspaces/project/switch")).andExpect(status().isOk());
        String path = "/api/boards/project";
        as(teammate, get(path)).andExpect(status().isOk()).andExpect(jsonPath("$.canEdit").value(true));
        String task = JsonPath.read(as(teammate, json(post(path + "/tasks"), """
                {"title":"Keep this card"}
                """)).andExpect(status().isCreated()).andReturn().getResponse().getContentAsString(), "$.id");

        as(owner, json(put("/api/workspaces/project/members/" + teammate.id() + "/role"), """
                {"role":"GUEST"}
                """)).andExpect(status().isOk());
        as(teammate, get(path)).andExpect(status().isOk())
                .andExpect(jsonPath("$.workspace.role").value("GUEST"))
                .andExpect(jsonPath("$.canEdit").value(false));
        for (var request : List.of(
                json(post("/api/boards"), "{\"name\":\"Blocked\"}"),
                json(put(path), "{\"name\":\"Blocked\"}"),
                put(path + "/archive"),
                json(post(path + "/tasks"), "{\"title\":\"Blocked\"}"),
                json(put(path + "/tasks/" + task), "{\"title\":\"Blocked\"}"),
                delete(path + "/tasks/" + task),
                json(put(path + "/tasks/" + task + "/column"), "{\"column\":\"DONE\"}"),
                json(put(path + "/tasks/" + task + "/assignee"), "{}"),
                json(put(path + "/limits/IN_PROGRESS"), "{\"limit\":4}"))) {
            as(teammate, request).andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.code").value("BOARD_READ_ONLY"));
        }
        as(owner, get(path)).andExpect(jsonPath("$.tasks[0].title").value("Keep this card"));
        as(owner, put("/api/workspaces/project/archive")).andExpect(status().isOk());
        as(owner, get(path)).andExpect(status().isOk()).andExpect(jsonPath("$.canEdit").value(false));
        as(owner, put(path + "/archive")).andExpect(status().isForbidden());
    }

    @Test
    void kanbanAndDocumentsUseCurrentWorkspaceRolesFromTheSameSession() throws Exception {
        var owner = register("workspaceowner");
        var author = register("documentauthor");
        var reviewer = register("reviewer");
        createWorkspace(owner, "review");
        addMember(owner, author, "review", "MEMBER");
        addMember(owner, reviewer, "review", "GUEST");
        as(author, post("/api/workspaces/review/switch")).andExpect(status().isOk());
        as(reviewer, post("/api/workspaces/review/switch")).andExpect(status().isOk());

        String doc = "/api/docs/" + JsonPath.read(as(author, json(post("/api/docs"), """
                {"title":"Review draft","content":"Ready for review"}
                """)).andExpect(status().isCreated())
                .andExpect(jsonPath("$.ownerId").value(author.id()))
                .andReturn().getResponse().getContentAsString(), "$.id");
        as(author, json(put(doc + "/permissions/" + reviewer.id()), """
                {"access":"VIEW"}
                """)).andExpect(status().isOk());
        as(author, post(doc + "/submit")).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("IN_REVIEW"));

        as(reviewer, get("/api/board")).andExpect(status().isOk())
                .andExpect(jsonPath("$.workspace.currentUser.role").value("GUEST"))
                .andExpect(jsonPath("$.canEdit").value(false));
        as(reviewer, get(doc)).andExpect(status().isOk())
                .andExpect(jsonPath("$.canEdit").value(false))
                .andExpect(jsonPath("$.nextActions").isEmpty());
        as(reviewer, post(doc + "/approve")).andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("NO_EDIT_ACCESS"));

        String rolePath = "/api/workspaces/review/members/" + reviewer.id() + "/role";
        as(owner, json(put(rolePath), """
                {"role":"ADMIN"}
                """)).andExpect(status().isOk());
        as(reviewer, get("/api/board")).andExpect(status().isOk())
                .andExpect(jsonPath("$.workspace.currentUser.role").value("ADMIN"))
                .andExpect(jsonPath("$.canEdit").value(true));
        as(reviewer, get("/api/docs")).andExpect(status().isOk())
                .andExpect(jsonPath("$.actingId").value(reviewer.id()))
                .andExpect(jsonPath("$.approverIds").value(containsInAnyOrder(owner.id(), reviewer.id())));
        as(reviewer, post(doc + "/approve")).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("APPROVED"))
                .andExpect(jsonPath("$.approvedBy").value(reviewer.id()));

        as(author, post(doc + "/reopen")).andExpect(status().isOk());
        as(author, post(doc + "/submit")).andExpect(status().isOk());
        as(owner, json(put(rolePath), """
                {"role":"MEMBER"}
                """)).andExpect(status().isOk());
        as(reviewer, post(doc + "/approve")).andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("NOT_APPROVER"));
        as(author, get(doc)).andExpect(jsonPath("$.status").value("IN_REVIEW"));

        createWorkspace(owner, "other");
        as(owner, get("/api/board")).andExpect(jsonPath("$.workspace.id").value("other"));
        as(owner, get("/api/docs")).andExpect(jsonPath("$.documents").isEmpty());
        as(owner, post(doc + "/approve")).andExpect(status().isNotFound());
        as(owner, post("/api/workspaces/review/switch")).andExpect(status().isOk());
        as(owner, post(doc + "/approve")).andExpect(status().isOk())
                .andExpect(jsonPath("$.approvedBy").value(owner.id()));
    }

    @Test
    void rejectsAnonymousInvalidSignedOutAndUnscopedSessions() throws Exception {
        mvc.perform(get("/api/board").header("X-Demo-User", "amy")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/boards").cookie(new Cookie("COLLAB_SESSION", "invalid")))
                .andExpect(status().isUnauthorized());
        var member = register("unscoped");
        as(member, get("/api/boards")).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("WORKSPACE_NOT_FOUND"));
        as(member, post("/api/auth/logout")).andExpect(status().isNoContent());
        as(member, get("/api/board")).andExpect(status().isUnauthorized());
    }

    private record Member(String id, Cookie session) {}

    private Member register(String username) throws Exception {
        String body = """
                {"username":"%s","email":"%s@example.test","displayName":"%s","password":"%s"}
                """.formatted(username, username, username, UUID.randomUUID() + "Aa1!");
        var response = mvc.perform(json(post("/api/auth/register"), body))
                .andExpect(status().isCreated()).andReturn().getResponse();
        return new Member(JsonPath.read(response.getContentAsString(), "$.user.id"), response.getCookie("COLLAB_SESSION"));
    }

    private void createWorkspace(Member member, String id) throws Exception {
        as(member, json(post("/api/workspaces"), """
                {"id":"%s","name":"%s"}
                """.formatted(id, id.repeat(120 / id.length()))))
                .andExpect(status().isCreated());
    }

    private void addMember(Member owner, Member teammate, String workspace, String role) throws Exception {
        as(owner, json(post("/api/workspaces/" + workspace + "/members"), """
                {"userId":"%s","role":"%s"}
                """.formatted(teammate.id(), role)))
                .andExpect(status().isCreated());
    }

    private ResultActions as(Member member, MockHttpServletRequestBuilder request) throws Exception {
        return mvc.perform(request.cookie(member.session()));
    }

    private static MockHttpServletRequestBuilder json(MockHttpServletRequestBuilder request, String body) {
        return request.contentType(APPLICATION_JSON).content(body);
    }
}
