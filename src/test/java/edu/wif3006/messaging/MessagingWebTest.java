package edu.wif3006.messaging;

import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.not;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import edu.wif3006.CollabWorkspaceApplication;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

@SpringBootTest(classes = CollabWorkspaceApplication.class, properties = "spring.datasource.url=jdbc:h2:mem:messaging-web")
@AutoConfigureMockMvc
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_EACH_TEST_METHOD)
class MessagingWebTest {
    private static final String GENERAL = "/api/channels/general";
    private static final String LEADS = "/api/channels/project-leads";
    @Autowired MockMvc mvc;

    @Test
    void servesTheChannelsPage() throws Exception {
        mvc.perform(get("/channels.html")).andExpect(status().isOk())
                .andExpect(content().string(containsString("Channel Messaging")))
                .andExpect(content().string(containsString("id=\"acting\"")));
        mvc.perform(get("/channels.js")).andExpect(status().isOk());
    }

    // UC-2.1
    @Test
    void listsChannelsVisibleToActingMemberWithActiveFilters() throws Exception {
        as("amy", get("/api/channels")).andExpect(status().isOk())
                .andExpect(jsonPath("$.actingId").value("amy"))
                .andExpect(jsonPath("$.members.length()").value(3))
                .andExpect(jsonPath("$.filters").value(contains("profanity", "keyword")))
                .andExpect(jsonPath("$.channels[*].id").value(contains("general", "random", "project-leads")));
        as("cam", get("/api/channels"))
                .andExpect(jsonPath("$.channels[*].id").value(not(hasItem("project-leads"))));
        as("zoe", get("/api/channels")).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("NOT_MEMBER"));
    }

    @Test
    void createsRenamesAndDeletesChannel() throws Exception {
        send("ben", post("/api/channels"), """
                {"name":"Design Review","description":"Diagrams","privateChannel":false}
                """).andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").value("design-review"))
                .andExpect(jsonPath("$.owner").value(true));
        send("cam", post("/api/channels"), """
                {"name":"design review","description":"","privateChannel":false}
                """).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("CHANNEL_EXISTS"));
        send("cam", put("/api/channels/design-review"), """
                {"name":"Mine","description":""}
                """).andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("NOT_CHANNEL_OWNER"));
        send("ben", put("/api/channels/design-review"), """
                {"name":"Design","description":"UML only"}
                """).andExpect(status().isOk()).andExpect(jsonPath("$.name").value("Design"));
        send("ben", post("/api/channels"), """
                {"name":" ","description":""}
                """).andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_INPUT"));

        as("ben", delete("/api/channels/design-review")).andExpect(status().isNoContent());
        as("ben", get("/api/channels/design-review")).andExpect(status().isNotFound());
    }

    @Test
    void ownerManagesPrivateChannelMembers() throws Exception {
        as("cam", get(LEADS)).andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("NO_ACCESS"));
        as("ben", put(LEADS + "/members/cam")).andExpect(status().isForbidden());
        as("amy", put(LEADS + "/members/cam")).andExpect(status().isOk())
                .andExpect(jsonPath("$.memberIds").value(contains("amy", "ben", "cam")));
        as("cam", get(LEADS)).andExpect(status().isOk());
        as("amy", delete(LEADS + "/members/cam")).andExpect(status().isOk());
        as("cam", get(LEADS)).andExpect(status().isForbidden());
    }

    @Test
    void postsEditsAndDeletesMessages() throws Exception {
        send("ben", post(GENERAL + "/messages"), """
                {"text":"Slides are uploaded"}
                """).andExpect(status().isCreated())
                .andExpect(jsonPath("$.messages[3].text").value("Slides are uploaded"))
                .andExpect(jsonPath("$.messages[3].canEdit").value(true));
        send("cam", put(GENERAL + "/messages/6"), """
                {"text":"Mine now"}
                """).andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("NOT_AUTHOR"));
        send("ben", put(GENERAL + "/messages/6"), """
                {"text":"Slides v2 are uploaded"}
                """).andExpect(status().isOk())
                .andExpect(jsonPath("$.messages[3].editedAt").isNotEmpty());
        as("amy", delete(GENERAL + "/messages/6")).andExpect(status().isOk())
                .andExpect(jsonPath("$.messages.length()").value(3));
    }

    // UC-2.3
    @Test
    void filtersBlockProfanityAndBannedKeywords() throws Exception {
        send("ben", post(GENERAL + "/messages"), """
                {"text":"this is damn broken"}
                """).andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("BLOCKED_BY_FILTER"))
                .andExpect(jsonPath("$.message").value(containsString("profanity")));
        send("cam", post(GENERAL + "/messages/3/replies"), """
                {"text":"anyone have the quiz answers?"}
                """).andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.message").value(containsString("keyword")));
        as("amy", get(GENERAL)).andExpect(jsonPath("$.messages.length()").value(3));
    }

    // UC-2.2
    @Test
    void repliesStayInTheirThread() throws Exception {
        as("amy", get(GENERAL)).andExpect(jsonPath("$.messages[2].replyCount").value(2));
        send("ben", post(GENERAL + "/messages/3/replies"), """
                {"text":"Thanks both"}
                """).andExpect(status().isCreated())
                .andExpect(jsonPath("$.parent.id").value(3))
                .andExpect(jsonPath("$.replies[*].text").value(contains(
                        "I'm drawing the OSGi one in draw.io.", "Great, post it here when it's ready.", "Thanks both")));
        send("ben", post(GENERAL + "/messages/4/replies"), """
                {"text":"nested"}
                """).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("NESTED_REPLY"));
        as("amy", get(GENERAL)).andExpect(jsonPath("$.messages.length()").value(3))
                .andExpect(jsonPath("$.messages[2].replyCount").value(3));
    }

    // UC-2.4
    @Test
    void channelOwnerPinsAnnouncements() throws Exception {
        as("cam", get(GENERAL)).andExpect(jsonPath("$.pinned[0].text").value(containsString("Demo video")));
        as("ben", put(GENERAL + "/messages/1/pin")).andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("NOT_CHANNEL_OWNER"));
        as("amy", put(GENERAL + "/messages/1/pin")).andExpect(status().isOk())
                .andExpect(jsonPath("$.pinned.length()").value(2));
        as("amy", put(GENERAL + "/messages/4/pin")).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("REPLY_NOT_PINNABLE"));
        as("amy", delete(GENERAL + "/messages/2/pin")).andExpect(status().isOk())
                .andExpect(jsonPath("$.pinned[*].id").value(contains(1)));
    }

    // UC-2.5
    @Test
    void searchFindsOnlyVisibleMessages() throws Exception {
        as("amy", get("/api/messages/search").param("q", "DEMO")).andExpect(status().isOk())
                .andExpect(jsonPath("$.hits.length()").value(2))
                .andExpect(jsonPath("$.hits[*].channelId").value(hasItem("project-leads")));
        as("cam", get("/api/messages/search").param("q", "demo"))
                .andExpect(jsonPath("$.hits.length()").value(1))
                .andExpect(jsonPath("$.hits[0].channelName").value("general"));
        as("ben", get("/api/messages/search").param("q", "osgi draw").param("channel", "general"))
                .andExpect(jsonPath("$.hits[0].message.parentId").value(3));
        as("cam", get("/api/messages/search").param("q", "demo").param("channel", "project-leads"))
                .andExpect(status().isForbidden());
        as("cam", get("/api/messages/search").param("q", "x")).andExpect(status().isBadRequest());
    }

    private ResultActions as(String member, MockHttpServletRequestBuilder request) throws Exception {
        return mvc.perform(request.header("X-Demo-User", member));
    }

    private ResultActions send(String member, MockHttpServletRequestBuilder request, String body) throws Exception {
        return as(member, request.contentType(APPLICATION_JSON).content(body));
    }
}
