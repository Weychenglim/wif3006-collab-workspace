package edu.wif3006.auth.web;

import com.jayway.jsonpath.JsonPath;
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
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:poll-workspace-test")
@AutoConfigureMockMvc
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_EACH_TEST_METHOD)
class PollWorkspaceWebTest {
    private static final String WORKSPACE = "/api/workspaces/student-demo";
    private static final String HUB = WORKSPACE + "/hub";
    private static final String POLL = """
            {"question":"When is the review?","options":["Tuesday","Thursday"]}
            """;

    @Autowired MockMvc mvc;

    @Test
    void signsInAndRunsTeamPollsThroughTheSharedWorkspace() throws Exception {
        mvc.perform(get("/polls.html")).andExpect(status().isOk())
                .andExpect(content().string(containsString("Team Polls")));
        mvc.perform(get("/workspace-navigation.js")).andExpect(status().isOk())
                .andExpect(content().string(containsString("/polls.html")));
        mvc.perform(get("/hub/workspace.js")).andExpect(status().isOk());
        mvc.perform(get(HUB)).andExpect(status().isUnauthorized());
        mvc.perform(get(HUB).header("X-Hub-Demo-Actor", "amy")).andExpect(status().isUnauthorized());

        String amy = login("amy");
        String ben = login("ben");
        String cam = login("cam");
        as(amy, get(HUB)).andExpect(status().isOk())
                .andExpect(jsonPath("$.member").value("Amy Tan"))
                .andExpect(jsonPath("$.activity[0].action").value("Workspace created"));
        as(cam, put(HUB + "/mute").contentType(APPLICATION_JSON).content("{\"muted\":true}"))
                .andExpect(status().isNoContent());

        String published = as(amy, post(HUB + "/polls").contentType(APPLICATION_JSON).content(POLL))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        String pollId = JsonPath.read(published, "$.id");
        as(ben, get(HUB)).andExpect(status().isOk())
                .andExpect(jsonPath("$.unread").value(1))
                .andExpect(jsonPath("$.alerts[0].pollId").value(pollId))
                .andExpect(jsonPath("$.alerts[0].channel").value("In-app"));
        as(cam, get(HUB)).andExpect(status().isOk())
                .andExpect(jsonPath("$.unread").value(0))
                .andExpect(jsonPath("$.polls[0].id").value(pollId));
        var voteUrl = HUB + "/polls/" + pollId + "/vote";
        as(ben, put(voteUrl).contentType(APPLICATION_JSON).content("{\"option\":1}"))
                .andExpect(status().isNoContent());
        as(ben, put(HUB + "/alerts/" + pollId + "/read")).andExpect(status().isNoContent());
        var closeUrl = HUB + "/polls/" + pollId + "/close";
        as(ben, put(closeUrl)).andExpect(status().isForbidden());
        as(amy, put(closeUrl)).andExpect(status().isNoContent());
        as(ben, get(HUB)).andExpect(status().isOk())
                .andExpect(jsonPath("$.unread").value(0))
                .andExpect(jsonPath("$.polls[0].closed").value(true))
                .andExpect(jsonPath("$.polls[0].options[1].votes").value(1));
    }

    @Test
    void keepsOtherWorkspacesPrivateAndHonoursReadOnlyWorkspaces() throws Exception {
        String amy = login("amy");
        String ben = login("ben");
        var privateHub = "/api/workspaces/poll-test-private/hub";
        as(amy, post("/api/workspaces").contentType(APPLICATION_JSON)
                .content("{\"id\":\"poll-test-private\",\"name\":\"Private poll workspace\"}"))
                .andExpect(status().isCreated());
        as(ben, get(privateHub)).andExpect(status().isForbidden());

        as(amy, put(WORKSPACE + "/members/ben/role").contentType(APPLICATION_JSON)
                .content("{\"role\":\"GUEST\"}")).andExpect(status().isOk());
        as(ben, get(HUB)).andExpect(status().isOk()).andExpect(jsonPath("$.canEditPolls").value(false));
        as(ben, post(HUB + "/polls").contentType(APPLICATION_JSON).content(POLL))
                .andExpect(status().isForbidden());

        as(amy, put("/api/workspaces/poll-test-private/archive")).andExpect(status().isOk());
        as(amy, get(privateHub)).andExpect(status().isOk()).andExpect(jsonPath("$.canEditPolls").value(false));
        as(amy, post(privateHub + "/polls").contentType(APPLICATION_JSON).content(POLL))
                .andExpect(status().isForbidden());
    }

    private String login(String username) throws Exception {
        String response = mvc.perform(post("/api/auth/login").contentType(APPLICATION_JSON)
                .content("{\"usernameOrEmail\":\"" + username + "\",\"password\":\"password123\"}"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        return JsonPath.read(response, "$.token");
    }

    private ResultActions as(String token, MockHttpServletRequestBuilder request) throws Exception {
        return mvc.perform(request.header("Authorization", "Bearer " + token));
    }
}
