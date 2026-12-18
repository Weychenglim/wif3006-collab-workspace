package edu.wif3006.auth.web;

import com.jayway.jsonpath.JsonPath;
import edu.wif3006.CollabWorkspaceApplication;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(classes = CollabWorkspaceApplication.class, properties = "spring.datasource.url=jdbc:h2:mem:auth-web")
@AutoConfigureMockMvc
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_EACH_TEST_METHOD)
class AuthWebTest {
    @Autowired MockMvc mvc;

    @Test
    void servesAuthPageAndScripts() throws Exception {
        mvc.perform(get("/auth.html")).andExpect(status().isOk())
                .andExpect(content().string(containsString("Workspace &amp; User Management")))
                .andExpect(content().string(containsString("id=\"login-form\"")));
        mvc.perform(get("/auth.js")).andExpect(status().isOk());
        mvc.perform(get("/auth.css")).andExpect(status().isOk());
    }

    @Test
    void registersLogsInManagesWorkspaceRbacInvitesAndActivityLog() throws Exception {
        mvc.perform(get("/api/auth/me")).andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));

        String danaBody = mvc.perform(post("/api/auth/register")
                        .contentType(APPLICATION_JSON)
                        .content("""
                                {"username":"dana","email":"dana@collab.local","displayName":"Dana Ng","password":"password123"}
                                """))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.user.id").value("dana"))
                .andReturn().getResponse().getContentAsString();
        String danaToken = JsonPath.read(danaBody, "$.token");

        String amyLogin = mvc.perform(post("/api/auth/login")
                        .contentType(APPLICATION_JSON)
                        .content("""
                                {"usernameOrEmail":"amy","password":"password123"}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.activeWorkspaceId").value("student-demo"))
                .andReturn().getResponse().getContentAsString();
        String amyToken = JsonPath.read(amyLogin, "$.token");

        // UC-1.4: Owner creates invite, Dana redeems it
        String inviteBody = auth(amyToken, post("/api/workspaces/student-demo/invites")
                .contentType(APPLICATION_JSON)
                .content("""
                        {"targetRole":"MEMBER","maxUses":2,"expiresInHours":24}
                        """))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        String inviteCode = JsonPath.read(inviteBody, "$.code");

        auth(danaToken, post("/api/invites/join")
                .contentType(APPLICATION_JSON)
                .content("{\"code\":\"" + inviteCode + "\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.currentRole").value("MEMBER"));

        // UC-1.3 & UC-1.5: MEMBER cannot view activity log or change roles; OWNER promotes to ADMIN
        auth(danaToken, get("/api/workspaces/student-demo/activity"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));

        auth(amyToken, put("/api/workspaces/student-demo/members/dana/role")
                .contentType(APPLICATION_JSON)
                .content("""
                        {"role":"ADMIN"}
                        """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.members[?(@.userId == 'dana')].role").value("ADMIN"));

        auth(danaToken, get("/api/workspaces/student-demo/activity?actionType=ROLE_CHANGED"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1));

        // UC-1.2: Create & switch workspace, then logout
        String wsBody = auth(danaToken, post("/api/workspaces")
                .contentType(APPLICATION_JSON)
                .content("""
                        {"name":"Design Guild"}
                        """))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.currentRole").value("OWNER"))
                .andReturn().getResponse().getContentAsString();
        String newWsId = JsonPath.read(wsBody, "$.id");

        auth(danaToken, put("/api/workspaces/" + newWsId)
                .contentType(APPLICATION_JSON)
                .content("""
                        {"name":"Design Studio"}
                        """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value("Design Studio"));

        auth(danaToken, post("/api/auth/logout")).andExpect(status().isNoContent());
        auth(danaToken, get("/api/auth/me")).andExpect(status().isUnauthorized());
    }

    @Test
    void authenticatedSessionIntegratesWithKanbanAndDocumentModules() throws Exception {
        String benLogin = mvc.perform(post("/api/auth/login")
                        .contentType(APPLICATION_JSON)
                        .content("""
                                {"usernameOrEmail":"ben@collab.local","password":"password123"}
                                """))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        String benToken = JsonPath.read(benLogin, "$.token");

        // Document Hub ActingMember resolves ben from Bearer token without X-Demo-User
        auth(benToken, get("/api/docs"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.actingId").value("ben"));

        // Kanban resolves the signed-in member instead of the startup demo identity.
        auth(benToken, get("/api/board"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.workspace.id").value("student-demo"))
                .andExpect(jsonPath("$.workspace.currentUser.id").value("ben"))
                .andExpect(jsonPath("$.workspace.role").value("MEMBER"))
                .andExpect(jsonPath("$.workspace.members.length()").value(3));
    }

    @Test
    void newUserWithoutWorkspaceOrWithCustomWorkspaceCanOpenDocsAndChannels() throws Exception {
        String erinBody = mvc.perform(post("/api/auth/register")
                        .contentType(APPLICATION_JSON)
                        .content("""
                                {"username":"erin","email":"erin@collab.local","displayName":"Erin Koh","password":"password123"}
                                """))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        String erinToken = JsonPath.read(erinBody, "$.token");

        auth(erinToken, get("/api/docs")).andExpect(status().isOk());
        auth(erinToken, get("/api/channels")).andExpect(status().isOk());

        auth(erinToken, post("/api/workspaces")
                        .contentType(APPLICATION_JSON)
                        .content("""
                                {"name":"Erin Solo"}
                                """))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.currentRole").value("OWNER"));

        auth(erinToken, get("/api/docs")).andExpect(status().isOk());
        auth(erinToken, get("/api/channels")).andExpect(status().isOk());
    }

    @Test
    void meAndSwitchOmitTokenAndOversizedPayloadsReturnBadRequest() throws Exception {
        String amyLogin = mvc.perform(post("/api/auth/login")
                        .contentType(APPLICATION_JSON)
                        .content("""
                                {"usernameOrEmail":"amy","password":"password123"}
                                """))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        String amyToken = JsonPath.read(amyLogin, "$.token");

        auth(amyToken, get("/api/auth/me"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.token").value(nullValue()));

        auth(amyToken, post("/api/workspaces/student-demo/switch"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.token").value(nullValue()));

        auth(amyToken, post("/api/workspaces")
                        .contentType(APPLICATION_JSON)
                        .content("{\"name\":\"" + "x".repeat(121) + "\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_INPUT"));
    }

    private ResultActions auth(String token, org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder builder)
            throws Exception {
        return mvc.perform(builder.header("Authorization", "Bearer " + token));
    }
}
