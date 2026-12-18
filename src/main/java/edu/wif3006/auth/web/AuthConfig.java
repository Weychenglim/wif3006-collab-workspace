package edu.wif3006.auth.web;

import edu.wif3006.auth.AuthRefused;
import edu.wif3006.auth.AuthWorkspaceHub;
import edu.wif3006.auth.AuthWorkspaceHub.ActivityEntry;
import edu.wif3006.auth.AuthWorkspaceHub.HubState;
import edu.wif3006.auth.AuthWorkspaceHub.Invite;
import edu.wif3006.auth.AuthWorkspaceHub.Membership;
import edu.wif3006.auth.AuthWorkspaceHub.Session;
import edu.wif3006.auth.AuthWorkspaceHub.User;
import edu.wif3006.auth.AuthWorkspaceHub.Workspace;
import edu.wif3006.auth.PasswordHasher;
import edu.wif3006.auth.Permission;
import edu.wif3006.auth.Role;
import edu.wif3006.docs.web.ActingMember;
import edu.wif3006.kanban.web.WorkspaceDirectory;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.sql.init.dependency.DependsOnDatabaseInitialization;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

/**
 * Spring configuration for Module 1 that seeds the demo workspace and supplies
 * WorkspaceDirectory (for Kanban) and ActingMember (for Document Hub).
 */
@Configuration
class AuthConfig {
    static final String SESSION_COOKIE = "COLLAB_SESSION";
    static final String DEMO_WORKSPACE_ID = "student-demo";

    @Bean
    @DependsOnDatabaseInitialization
    WorkspaceDirectory authWorkspaceDirectory(JdbcAuthStore store, Clock clock,
                                             @Value("${docs.approvers:amy}") Set<String> docApprovers) {
        store.seedIfEmpty(() -> sampleState(clock));
        Set<String> approverIds = Set.copyOf(docApprovers);
        return new WorkspaceDirectory() {
            @Override
            public WorkspaceDirectory.Workspace currentWorkspace() {
                return resolveWorkspace(store, clock, approverIds);
            }

            @Override
            public BoardAccess kanbanAccess() {
                String token = extractToken(currentRequest()).orElse(null);
                return store.read(clock, hub -> {
                    Session session = hub.authenticate(token);
                    if (session.activeWorkspaceId() == null) {
                        throw new AuthRefused(AuthRefused.Reason.WORKSPACE_NOT_FOUND,
                                "Create or join a workspace before opening Kanban.");
                    }
                    AuthWorkspaceHub.Workspace workspace = hub.getWorkspace(session.userId(), session.activeWorkspaceId());
                    Role role = workspace.membershipOf(session.userId()).orElseThrow().role();
                    if (!role.has(Permission.VIEW_CONTENT)) {
                        throw new AuthRefused(AuthRefused.Reason.FORBIDDEN, "You cannot view this workspace.");
                    }
                    return new BoardAccess(workspaceView(hub, workspace, session.userId(), role),
                            !workspace.archived() && role.has(Permission.EDIT_CONTENT));
                });
            }
        };
    }

    @Bean
    ActingMember authActingMember(JdbcAuthStore store, WorkspaceDirectory directory, Clock clock) {
        return request -> {
            Optional<String> token = extractToken(request);
            if (token.isPresent()) {
                try {
                    String userId = store.read(clock, hub -> hub.authenticate(token.get()).userId());
                    WorkspaceDirectory.Workspace current = directory.currentWorkspace();
                    boolean isMember = current.members().stream().anyMatch(m -> m.id().equals(userId));
                    return isMember ? userId : current.currentUser().id();
                } catch (AuthRefused ignored) {
                    // Invalid/expired token falls back to demo header when browsing without auth.
                }
            }
            String demoHeader = request.getHeader("X-Demo-User");
            if (demoHeader != null && !demoHeader.isBlank()) {
                return demoHeader.trim();
            }
            return directory.currentWorkspace().currentUser().id();
        };
    }

    static Optional<String> extractToken(HttpServletRequest request) {
        if (request == null) {
            return Optional.empty();
        }
        String auth = request.getHeader("Authorization");
        if (auth != null && auth.startsWith("Bearer ") && auth.length() > 7) {
            return Optional.of(auth.substring(7).trim());
        }
        String tokenHeader = request.getHeader("X-Auth-Token");
        if (tokenHeader != null && !tokenHeader.isBlank()) {
            return Optional.of(tokenHeader.trim());
        }
        if (request.getCookies() != null) {
            for (Cookie cookie : request.getCookies()) {
                if (SESSION_COOKIE.equals(cookie.getName()) && cookie.getValue() != null && !cookie.getValue().isBlank()) {
                    return Optional.of(cookie.getValue().trim());
                }
            }
        }
        return Optional.empty();
    }

    private static WorkspaceDirectory.Workspace resolveWorkspace(JdbcAuthStore store, Clock clock, Set<String> docApprovers) {
        HttpServletRequest request = currentRequest();
        Optional<String> token = extractToken(request);
        String demoUser = request == null ? null : request.getHeader("X-Demo-User");

        return store.read(clock, hub -> {
            String activeUserId = null;
            String workspaceId = DEMO_WORKSPACE_ID;

            if (token.isPresent()) {
                try {
                    Session session = hub.authenticate(token.get());
                    activeUserId = session.userId();
                    if (session.activeWorkspaceId() != null) {
                        workspaceId = session.activeWorkspaceId();
                    }
                } catch (AuthRefused ignored) {
                    // Fall back to default demo workspace if token is absent/expired.
                }
            }

            if (activeUserId == null && demoUser != null && !demoUser.isBlank() && hub.findUser(demoUser.trim()).isPresent()) {
                activeUserId = demoUser.trim();
            }

            // shortcut: falls back to student-demo when active workspace lacks docs.approvers until Module 4 derives approvers from roles
            Workspace ws = hub.findWorkspace(workspaceId)
                    .filter(w -> DEMO_WORKSPACE_ID.equals(w.id())
                            || docApprovers.stream().allMatch(id -> w.membershipOf(id).isPresent()))
                    .or(() -> hub.findWorkspace(DEMO_WORKSPACE_ID))
                    .orElseThrow();
            String resolvedUserId = activeUserId;
            if (resolvedUserId == null || ws.membershipOf(resolvedUserId).isEmpty()) {
                resolvedUserId = ws.members().get(0).userId();
            }
            Role role = ws.membershipOf(resolvedUserId).map(Membership::role).orElse(Role.MEMBER);
            return workspaceView(hub, ws, resolvedUserId, role);
        });
    }

    private static WorkspaceDirectory.Workspace workspaceView(AuthWorkspaceHub hub, Workspace workspace,
                                                               String userId, Role role) {
        Map<String, User> users = hub.allUsers().stream().collect(Collectors.toMap(User::id, user -> user));
        User current = users.get(userId);
        List<WorkspaceDirectory.Member> members = workspace.members().stream()
                .map(member -> {
                    User user = users.get(member.userId());
                    return new WorkspaceDirectory.Member(member.userId(), user == null ? member.userId() : user.displayName());
                })
                .toList();
        return new WorkspaceDirectory.Workspace(workspace.id(), workspace.name(),
                new WorkspaceDirectory.Member(current.id(), current.displayName()), role.name(), members);
    }

    private static HttpServletRequest currentRequest() {
        var attrs = RequestContextHolder.getRequestAttributes();
        return attrs instanceof ServletRequestAttributes sra ? sra.getRequest() : null;
    }

    private static HubState sampleState(Clock clock) {
        Instant now = clock.instant();
        String demoPasswordHash = PasswordHasher.hash("password123");
        List<User> users = List.of(
                new User("amy", "amy", "amy@collab.local", "Amy Tan", demoPasswordHash, now),
                new User("ben", "ben", "ben@collab.local", "Ben Lee", demoPasswordHash, now),
                new User("cam", "cam", "cam@collab.local", "Cam Patel", demoPasswordHash, now));

        List<Membership> members = List.of(
                new Membership("amy", Role.OWNER, now),
                new Membership("ben", Role.MEMBER, now),
                new Membership("cam", Role.MEMBER, now));
        Workspace demoWs = new Workspace(DEMO_WORKSPACE_ID, "Student project", false, "amy", now, members);

        Invite demoInvite = new Invite("JOIN-DEMO-2026", DEMO_WORKSPACE_ID, Role.MEMBER, "amy",
                now, now.plus(Duration.ofDays(30)), 5, 0, false);

        List<ActivityEntry> activity = List.of(
                new ActivityEntry(1, DEMO_WORKSPACE_ID, "amy", "WORKSPACE_CREATED", DEMO_WORKSPACE_ID, "Student project", now),
                new ActivityEntry(2, DEMO_WORKSPACE_ID, "amy", "MEMBER_ADDED", "ben", "Role: MEMBER", now),
                new ActivityEntry(3, DEMO_WORKSPACE_ID, "amy", "MEMBER_ADDED", "cam", "Role: MEMBER", now),
                new ActivityEntry(4, DEMO_WORKSPACE_ID, "amy", "INVITE_CREATED", "JOIN-DEMO-2026", "Role: MEMBER, maxUses: 5", now));

        return new HubState(users, List.of(demoWs), List.of(), List.of(demoInvite), activity);
    }
}
