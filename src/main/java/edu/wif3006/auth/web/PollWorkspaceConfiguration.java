package edu.wif3006.auth.web;

import edu.wif3006.auth.AuthRefused;
import edu.wif3006.auth.AuthWorkspaceHub.ActivityEntry;
import edu.wif3006.auth.AuthWorkspaceHub.User;
import edu.wif3006.auth.Role;
import java.time.Clock;
import java.util.List;
import java.util.Set;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import team15.hub.HubDirectory;
import team15.hub.HubModels.Activity;
import team15.hub.HubModels.Member;
import team15.spring.HubSpringConfiguration;
import team15.spring.SpringHubController;

@Configuration(proxyBeanMethods = false)
@Import(HubSpringConfiguration.class)
class PollWorkspaceConfiguration {
    private static final Set<String> TIMELINE_EVENTS = Set.of(
            "WORKSPACE_CREATED", "WORKSPACE_RENAMED", "WORKSPACE_ARCHIVED");

    @Bean
    SpringHubController.Identity pollIdentity(JdbcAuthStore store, Clock clock) {
        return request -> AuthConfig.extractToken(request).map(token -> {
            try {
                return store.read(clock, hub -> hub.authenticate(token).userId());
            } catch (AuthRefused invalidSession) {
                return null;
            }
        }).orElse(null);
    }

    @Bean
    HubDirectory pollDirectory(JdbcAuthStore store, Clock clock) {
        return new HubDirectory() {
            @Override
            public List<Member> members(String workspaceId) {
                return store.read(clock, hub -> hub.findWorkspace(workspaceId)
                        .map(workspace -> workspace.members().stream()
                                .map(member -> new Member(member.userId(),
                                        hub.findUser(member.userId()).map(User::displayName).orElse(member.userId()),
                                        workspace.archived() ? Role.GUEST.name() : member.role().name()))
                                .toList())
                        .orElseGet(List::of));
            }

            @Override
            public List<Activity> recentActivity(String workspaceId) {
                return store.read(clock, hub -> hub.snapshot().activityLog().stream()
                        .filter(entry -> entry.workspaceId().equals(workspaceId))
                        .filter(entry -> TIMELINE_EVENTS.contains(entry.actionType()))
                        .map(PollWorkspaceConfiguration::workspaceEvent)
                        .toList());
            }
        };
    }

    private static Activity workspaceEvent(ActivityEntry entry) {
        String label = switch (entry.actionType()) {
            case "WORKSPACE_CREATED" -> "Workspace created";
            case "WORKSPACE_RENAMED" -> "Workspace renamed";
            case "WORKSPACE_ARCHIVED" -> "Workspace archived";
            default -> throw new IllegalArgumentException("Unexpected workspace timeline event");
        };
        return new Activity(entry.occurredAt().toString(), label, entry.details());
    }
}
