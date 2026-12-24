package edu.wif3006.auth.web;

import com.jayway.jsonpath.JsonPath;
import edu.wif3006.CollabWorkspaceApplication;
import jakarta.servlet.http.Cookie;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.nullValue;
import static org.junit.jupiter.api.Assertions.assertNotNull;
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

    @Test
    void sessionCookieAuthenticatesRequestsAndClearsOnLogout() throws Exception {
        var loginResult = mvc.perform(post("/api/auth/login")
                        .contentType(APPLICATION_JSON)
                        .content("""
                                {"usernameOrEmail":"amy","password":"password123"}
                                """))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.SET_COOKIE, containsString("COLLAB_SESSION=")))
                .andExpect(header().string(HttpHeaders.SET_COOKIE, containsString("HttpOnly")))
                .andReturn();
        Cookie sessionCookie = loginResult.getResponse().getCookie("COLLAB_SESSION");
        assertNotNull(sessionCookie);

        mvc.perform(get("/api/auth/me").cookie(sessionCookie))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.user.id").value("amy"));
        mvc.perform(get("/api/workspaces").cookie(sessionCookie))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].id").value("student-demo"));

        mvc.perform(post("/api/auth/logout").cookie(sessionCookie))
                .andExpect(status().isNoContent())
                .andExpect(header().string(HttpHeaders.SET_COOKIE, containsString("Max-Age=0")));

        mvc.perform(get("/api/auth/me").cookie(sessionCookie))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
    }

    @Test
    void addsRemovesAndLeavesMembersWithRbacAndSoleOwnerGuards() throws Exception {
        String danaToken = registerUser("dana", "dana@collab.local", "Dana Ng");
        registerUser("erin", "erin@collab.local", "Erin Koh");
        String amyToken = loginUser("amy");

        auth(amyToken, post("/api/workspaces/student-demo/members")
                        .contentType(APPLICATION_JSON)
                        .content("""
                                {"userId":"dana","role":"ADMIN"}
                                """))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.members[?(@.userId == 'dana')].role").value("ADMIN"));

        auth(danaToken, post("/api/workspaces/student-demo/members")
                        .contentType(APPLICATION_JSON)
                        .content("""
                                {"userId":"erin","role":"ADMIN"}
                                """))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));

        auth(danaToken, post("/api/workspaces/student-demo/members")
                        .contentType(APPLICATION_JSON)
                        .content("""
                                {"userId":"erin@collab.local","role":"GUEST"}
                                """))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.members[?(@.userId == 'erin')].role").value("GUEST"));

        auth(danaToken, delete("/api/workspaces/student-demo/members/erin"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.members[?(@.userId == 'erin')]").isEmpty());

        auth(danaToken, delete("/api/workspaces/student-demo/members/dana"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.members[?(@.userId == 'dana')]").isEmpty());

        auth(amyToken, delete("/api/workspaces/student-demo/members/amy"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("LAST_OWNER_PROTECTED"));
    }

    @Test
    void archivesWorkspaceAndRefusesFurtherMutations() throws Exception {
        registerUser("dana", "dana@collab.local", "Dana Ng");
        String amyToken = loginUser("amy");

        auth(amyToken, put("/api/workspaces/student-demo/archive"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.archived").value(true));

        auth(amyToken, put("/api/workspaces/student-demo")
                        .contentType(APPLICATION_JSON)
                        .content("""
                                {"name":"Renamed After Archive"}
                                """))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("WORKSPACE_ARCHIVED"));

        auth(amyToken, post("/api/workspaces/student-demo/invites")
                        .contentType(APPLICATION_JSON)
                        .content("""
                                {"targetRole":"MEMBER","maxUses":1,"expiresInHours":12}
                                """))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("WORKSPACE_ARCHIVED"));

        auth(amyToken, post("/api/workspaces/student-demo/members")
                        .contentType(APPLICATION_JSON)
                        .content("""
                                {"userId":"dana","role":"MEMBER"}
                                """))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("WORKSPACE_ARCHIVED"));
    }

    @Test
    void revokesAndExhaustsInvitesAndFiltersActivityByTimeWindow() throws Exception {
        String danaToken = registerUser("dana", "dana@collab.local", "Dana Ng");
        String erinToken = registerUser("erin", "erin@collab.local", "Erin Koh");
        String amyToken = loginUser("amy");

        String singleUseBody = auth(amyToken, post("/api/workspaces/student-demo/invites")
                        .contentType(APPLICATION_JSON)
                        .content("""
                                {"targetRole":"MEMBER","maxUses":1,"expiresInHours":24}
                                """))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        String singleUseCode = JsonPath.read(singleUseBody, "$.code");

        auth(danaToken, post("/api/invites/join")
                        .contentType(APPLICATION_JSON)
                        .content("{\"code\":\"" + singleUseCode + "\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.currentRole").value("MEMBER"));

        auth(erinToken, post("/api/invites/join")
                        .contentType(APPLICATION_JSON)
                        .content("{\"code\":\"" + singleUseCode + "\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("INVITE_EXHAUSTED"));

        String revokedBody = auth(amyToken, post("/api/workspaces/student-demo/invites")
                        .contentType(APPLICATION_JSON)
                        .content("""
                                {"targetRole":"GUEST","maxUses":2,"expiresInHours":24}
                                """))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        String revokedCode = JsonPath.read(revokedBody, "$.code");

        auth(amyToken, delete("/api/workspaces/student-demo/invites/" + revokedCode))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.revoked").value(true));

        auth(erinToken, post("/api/invites/join")
                        .contentType(APPLICATION_JSON)
                        .content("{\"code\":\"" + revokedCode + "\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("INVITE_REVOKED"));

        Instant now = Instant.now();
        auth(amyToken, get("/api/workspaces/student-demo/activity")
                        .param("from", now.plus(1, ChronoUnit.DAYS).toString())
                        .param("to", now.plus(2, ChronoUnit.DAYS).toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(0));

        auth(amyToken, get("/api/workspaces/student-demo/activity")
                        .param("from", now.minus(1, ChronoUnit.DAYS).toString())
                        .param("to", now.plus(1, ChronoUnit.DAYS).toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].actionType").value("INVITE_REVOKED"));
    }

    private String registerUser(String username, String email, String displayName) throws Exception {
        String body = mvc.perform(post("/api/auth/register")
                        .contentType(APPLICATION_JSON)
                        .content("{\"username\":\"" + username + "\",\"email\":\"" + email
                                + "\",\"displayName\":\"" + displayName + "\",\"password\":\"password123\"}"))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        return JsonPath.read(body, "$.token");
    }

    private String loginUser(String usernameOrEmail) throws Exception {
        String body = mvc.perform(post("/api/auth/login")
                        .contentType(APPLICATION_JSON)
                        .content("{\"usernameOrEmail\":\"" + usernameOrEmail + "\",\"password\":\"password123\"}"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        return JsonPath.read(body, "$.token");
    }

    private ResultActions auth(String token, org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder builder)
            throws Exception {
        return mvc.perform(builder.header("Authorization", "Bearer " + token));
    }
}
