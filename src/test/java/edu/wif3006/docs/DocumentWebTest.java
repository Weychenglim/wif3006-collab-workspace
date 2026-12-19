package edu.wif3006.docs;

import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.jayway.jsonpath.JsonPath;
import edu.wif3006.CollabWorkspaceApplication;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

@SpringBootTest(classes = CollabWorkspaceApplication.class, properties = "spring.datasource.url=jdbc:h2:mem:docs-web")
@AutoConfigureMockMvc
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_EACH_TEST_METHOD)
class DocumentWebTest {
    private static final String PROPOSAL = "/api/docs/proposal";
    private static final String NOTES = "/api/docs/meeting-notes";
    @Autowired MockMvc mvc;

    @Test
    void servesTheDocumentHubPage() throws Exception {
        mvc.perform(get("/docs.html")).andExpect(status().isOk())
                .andExpect(content().string(containsString("Shared Document Hub")))
                .andExpect(content().string(containsString("id=\"acting\"")));
        mvc.perform(get("/docs.js")).andExpect(status().isOk());
    }

    @Test
    void listsOnlyDocumentsVisibleToActingMember() throws Exception {
        as("amy", get("/api/docs")).andExpect(status().isOk())
                .andExpect(jsonPath("$.actingId").value("amy"))
                .andExpect(jsonPath("$.members.length()").value(3))
                .andExpect(jsonPath("$.approverIds[0]").value("amy"))
                .andExpect(jsonPath("$.documents[*].id").value(containsInAnyOrder("proposal", "meeting-notes", "guidelines")))
                .andExpect(jsonPath("$.documents[?(@.id == 'meeting-notes')].awaitingReview").value(true));
        mvc.perform(get("/api/docs")).andExpect(jsonPath("$.actingId").value("amy"));
        as("zoe", get("/api/docs")).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("NOT_MEMBER"));
    }

    @Test
    void createsEditsAndDeletesDocument() throws Exception {
        String path = "/api/docs/" + JsonPath.read(send("ben", post("/api/docs"), """
                {"title":"Slides","content":"Outline"}
                """).andExpect(status().isCreated())
                .andExpect(jsonPath("$.ownerId").value("ben"))
                .andExpect(jsonPath("$.status").value("DRAFT"))
                .andExpect(jsonPath("$.revision").value(1))
                .andReturn().getResponse().getContentAsString(), "$.id");

        send("ben", put(path), """
                {"baseRevision":1,"title":"Slides","content":"Outline v2"}
                """).andExpect(status().isOk()).andExpect(jsonPath("$.revision").value(2));
        send("ben", put(path), """
                {"baseRevision":1,"title":"Slides","content":"stale"}
                """).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("DOCUMENT_CHANGED"));
        send("ben", post("/api/docs"), """
                {"title":" ","content":""}
                """).andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_INPUT"));
        as("cam", get(path)).andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("NO_ACCESS"));

        as("ben", delete(path)).andExpect(status().isNoContent());
        as("ben", get(path)).andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("NOT_FOUND"));
    }

    @Test
    void readOnlyAndLockedDocumentsCannotBeEdited() throws Exception {
        as("cam", get(PROPOSAL)).andExpect(jsonPath("$.canEdit").value(false));
        send("cam", put(PROPOSAL), """
                {"baseRevision":2,"title":"Mine","content":""}
                """).andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("NO_EDIT_ACCESS"));
        send("ben", put(NOTES), """
                {"baseRevision":1,"title":"Late","content":""}
                """).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("DOCUMENT_LOCKED"));
        as("ben", delete(PROPOSAL)).andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("NOT_OWNER"));
    }

    @Test
    void showsVersionHistoryAndRestoresOldVersion() throws Exception {
        as("amy", get(PROPOSAL)).andExpect(jsonPath("$.versions[*].number").value(containsInAnyOrder(2, 1)))
                .andExpect(jsonPath("$.versions[0].number").value(2));
        as("cam", get(PROPOSAL + "/versions/1")).andExpect(status().isOk())
                .andExpect(jsonPath("$.content").value("Goal: a shared workspace for student teams."));

        as("ben", post(PROPOSAL + "/versions/1/restore")).andExpect(status().isOk())
                .andExpect(jsonPath("$.revision").value(3))
                .andExpect(jsonPath("$.content").value("Goal: a shared workspace for student teams."));
        as("ben", post(PROPOSAL + "/versions/3/restore")).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("ALREADY_CURRENT"));
        as("cam", post(PROPOSAL + "/versions/1/restore")).andExpect(status().isForbidden());
        as("ben", get(PROPOSAL + "/versions/9")).andExpect(status().isNotFound());
        as("ben", post(NOTES + "/versions/1/restore")).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("DOCUMENT_LOCKED"));
    }

    @Test
    void ownerManagesSharePermissions() throws Exception {
        send("amy", put(PROPOSAL + "/permissions/cam"), """
                {"access":"EDIT"}
                """).andExpect(status().isOk()).andExpect(jsonPath("$.permissions.cam").value("EDIT"));
        as("cam", get(PROPOSAL)).andExpect(jsonPath("$.canEdit").value(true))
                .andExpect(jsonPath("$.permissions.ben").value("EDIT"));
        send("ben", put(PROPOSAL + "/permissions/cam"), """
                {"access":"VIEW"}
                """).andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("NOT_OWNER"));
        send("amy", put(PROPOSAL + "/permissions/zoe"), """
                {"access":"VIEW"}
                """).andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("NOT_MEMBER"));
        send("amy", put(PROPOSAL + "/permissions/amy"), """
                {"access":"VIEW"}
                """).andExpect(status().isBadRequest());

        as("amy", delete(PROPOSAL + "/permissions/cam")).andExpect(status().isOk());
        as("cam", get(PROPOSAL)).andExpect(status().isForbidden());
    }

    @Test
    void membersCommentAndOwnerResolves() throws Exception {
        send("ben", post(PROPOSAL + "/comments"), """
                {"text":"Timeline added"}
                """).andExpect(status().isCreated())
                .andExpect(jsonPath("$.comments[1].authorId").value("ben"))
                .andExpect(jsonPath("$.comments[1].versionNumber").value(2));
        send("ben", put(PROPOSAL + "/comments/1"), """
                {"text":"Not mine"}
                """).andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("NOT_COMMENT_AUTHOR"));
        send("cam", put(PROPOSAL + "/comments/1"), """
                {"text":"Can we add a timeline please?"}
                """).andExpect(status().isOk()).andExpect(jsonPath("$.comments[0].text").value("Can we add a timeline please?"));
        send("cam", put(PROPOSAL + "/comments/1/resolved"), """
                {"resolved":true}
                """).andExpect(status().isForbidden());
        send("amy", put(PROPOSAL + "/comments/1/resolved"), """
                {"resolved":true}
                """).andExpect(status().isOk()).andExpect(jsonPath("$.comments[0].resolved").value(true));
        send("ben", post(PROPOSAL + "/comments"), """
                {"text":""}
                """).andExpect(status().isBadRequest());
        as("ben", delete(PROPOSAL + "/comments/2")).andExpect(status().isOk())
                .andExpect(jsonPath("$.comments.length()").value(1));
        send("ben", post("/api/docs/report/comments"), """
                {"text":"Seen"}
                """).andExpect(status().isCreated());
        send("amy", post("/api/docs/report/comments"), """
                {"text":"Hi"}
                """).andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("NO_ACCESS"));
    }

    @Test
    void approverApprovesAndOwnerReopens() throws Exception {
        as("amy", get(NOTES)).andExpect(jsonPath("$.nextActions").value(containsInAnyOrder("APPROVE", "REJECT")));
        as("ben", post(NOTES + "/approve")).andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("NOT_APPROVER"));
        as("amy", post(NOTES + "/approve")).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("APPROVED"))
                .andExpect(jsonPath("$.approvedBy").value("amy"));
        as("amy", get(NOTES)).andExpect(status().isForbidden());
        as("ben", get(NOTES)).andExpect(jsonPath("$.nextActions[0]").value("REOPEN"));
        as("ben", post(NOTES + "/reopen")).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("DRAFT"))
                .andExpect(jsonPath("$.workflow.length()").value(3));
    }

    @Test
    void workspaceAdminBecomesApprover() throws Exception {
        as("cam", post(NOTES + "/approve")).andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("NOT_APPROVER"));
        setRole("cam", "ADMIN");

        as("cam", get("/api/docs")).andExpect(jsonPath("$.approverIds").value(containsInAnyOrder("amy", "cam")));
        as("cam", post(NOTES + "/approve")).andExpect(status().isOk())
                .andExpect(jsonPath("$.approvedBy").value("cam"));
    }

    @Test
    void workspaceGuestCanOnlyView() throws Exception {
        setRole("cam", "GUEST");

        as("cam", get("/api/docs")).andExpect(status().isOk())
                .andExpect(jsonPath("$.members[?(@.id == 'cam')].role").value("GUEST"));
        as("cam", get(NOTES)).andExpect(status().isOk())
                .andExpect(jsonPath("$.canEdit").value(false))
                .andExpect(jsonPath("$.nextActions.length()").value(0));
        send("cam", put(NOTES), """
                {"baseRevision":1,"title":"Notes","content":"Changed"}
                """).andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("NO_EDIT_ACCESS"));
        send("cam", post(NOTES + "/comments"), """
                {"text":"Hi"}
                """).andExpect(status().isForbidden());
        send("cam", post("/api/docs"), """
                {"title":"Mine","content":"Text"}
                """).andExpect(status().isForbidden());
        as("cam", delete("/api/docs/report")).andExpect(status().isForbidden());
    }

    @Test
    void submitAndRejectFollowWorkflowRules() throws Exception {
        as("amy", post(PROPOSAL + "/approve")).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("INVALID_TRANSITION"));
        as("cam", post(PROPOSAL + "/submit")).andExpect(status().isForbidden());
        as("ben", post(PROPOSAL + "/submit")).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("IN_REVIEW"))
                .andExpect(jsonPath("$.submittedBy").value("ben"));
        send("amy", post(PROPOSAL + "/reject"), """
                {"reason":" "}
                """).andExpect(status().isBadRequest());
        send("amy", post(PROPOSAL + "/reject"), """
                {"reason":"Add a timeline"}
                """).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("DRAFT"))
                .andExpect(jsonPath("$.workflow[1].reason").value("Add a timeline"));

        as("amy", post(PROPOSAL + "/submit")).andExpect(status().isOk());
        as("amy", post(PROPOSAL + "/approve")).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("SELF_APPROVAL"));
    }

    // amy (OWNER) changes a member's role through Module 1
    private void setRole(String member, String role) throws Exception {
        String token = JsonPath.read(mvc.perform(post("/api/auth/login").contentType(APPLICATION_JSON)
                        .content("""
                                {"usernameOrEmail":"amy","password":"password123"}
                                """))
                .andReturn().getResponse().getContentAsString(), "$.token");
        mvc.perform(put("/api/workspaces/student-demo/members/" + member + "/role")
                        .header("Authorization", "Bearer " + token).contentType(APPLICATION_JSON)
                        .content("{\"role\":\"" + role + "\"}"))
                .andExpect(status().isOk());
    }

    private ResultActions as(String member, MockHttpServletRequestBuilder request) throws Exception {
        return mvc.perform(request.header("X-Demo-User", member));
    }

    private ResultActions send(String member, MockHttpServletRequestBuilder request, String body) throws Exception {
        return as(member, request.contentType(APPLICATION_JSON).content(body));
    }
}
