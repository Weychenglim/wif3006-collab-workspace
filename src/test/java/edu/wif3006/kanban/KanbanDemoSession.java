package edu.wif3006.kanban;

import jakarta.servlet.http.Cookie;
import org.springframework.test.web.servlet.MockMvc;

import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

public final class KanbanDemoSession {
    private KanbanDemoSession() {}

    public static Cookie loginAsDemoOwner(MockMvc mvc) throws Exception {
        // These are the public sample account values seeded by the application.
        return mvc.perform(post("/api/auth/login").contentType(APPLICATION_JSON).content("""
                {"usernameOrEmail":"amy","password":"password123"}
                """))
                .andExpect(status().isOk()).andReturn().getResponse().getCookie("COLLAB_SESSION");
    }
}
