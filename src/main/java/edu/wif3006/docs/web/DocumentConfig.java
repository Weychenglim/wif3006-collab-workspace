package edu.wif3006.docs.web;

import edu.wif3006.docs.DocumentHub;
import edu.wif3006.docs.SharedDocument;
import edu.wif3006.kanban.web.WorkspaceDirectory;
import java.time.Clock;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import static edu.wif3006.docs.SharedDocument.Access.EDIT;
import static edu.wif3006.docs.SharedDocument.Access.VIEW;

// document hub beans
@Configuration
class DocumentConfig {
    private static final Set<String> APPROVER_ROLES = Set.of("OWNER", "ADMIN");

    // workspace owners and admins approve documents
    static Set<String> approverIds(WorkspaceDirectory.Workspace workspace) {
        return workspace.members().stream()
                .filter(m -> APPROVER_ROLES.contains(m.role()))
                .map(WorkspaceDirectory.Member::id).collect(Collectors.toUnmodifiableSet());
    }

    // demo only: pick the acting member with the X-Demo-User header
    @Bean
    @ConditionalOnMissingBean
    ActingMember demoActingMember(WorkspaceDirectory directory) {
        return request -> {
            String id = request.getHeader("X-Demo-User");
            return id == null || id.isBlank() ? directory.currentWorkspace().currentUser().id() : id;
        };
    }

    @Bean
    ApplicationRunner seedDocuments(JdbcDocumentStore store, WorkspaceDirectory directory, Clock clock) {
        return args -> {
            var workspace = directory.currentWorkspace();
            Set<String> members = workspace.members().stream()
                    .map(WorkspaceDirectory.Member::id).collect(Collectors.toUnmodifiableSet());
            DocumentHub hub = new DocumentHub(members, approverIds(workspace), clock);
            store.seed(workspace.id(), () -> samples(hub));
        };
    }

    // one sample per status, plus a rejected one
    private static List<SharedDocument.State> samples(DocumentHub hub) {
        SharedDocument draft = hub.create("amy", "proposal", "Project proposal",
                "Goal: a shared workspace for student teams.");
        draft.share("amy", "ben", EDIT);
        draft.share("amy", "cam", VIEW);
        draft.edit("ben", 1, "Project proposal", "Goal: a shared workspace for student teams.\nScope: five modules.");
        draft.addComment("cam", "Can we add a timeline?");

        SharedDocument review = hub.create("ben", "meeting-notes", "Meeting notes week 10",
                "Agreed demo order and video length.");
        review.share("ben", "cam", EDIT);
        review.addComment("cam", "Looks complete to me.");
        review.submit("ben");

        SharedDocument approved = hub.create("ben", "guidelines", "Coding guidelines",
                "Constructor injection only. Small commits.");
        approved.share("ben", "amy", VIEW);
        approved.share("ben", "cam", VIEW);
        approved.submit("ben");
        approved.approve("amy");

        SharedDocument rejected = hub.create("cam", "report", "Report draft", "Introduction and scope.");
        rejected.share("cam", "ben", VIEW);
        rejected.submit("cam");
        rejected.reject("amy", "Please add references.");

        return List.of(draft.state(), review.state(), approved.state(), rejected.state());
    }
}
