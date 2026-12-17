package edu.wif3006.auth.web;

import edu.wif3006.auth.AuthRefused;
import edu.wif3006.auth.AuthWorkspaceHub;
import edu.wif3006.auth.AuthWorkspaceHub.ActivityEntry;
import edu.wif3006.auth.AuthWorkspaceHub.Invite;
import edu.wif3006.auth.AuthWorkspaceHub.Session;
import edu.wif3006.auth.AuthWorkspaceHub.User;
import edu.wif3006.auth.AuthWorkspaceHub.Workspace;
import edu.wif3006.auth.Role;
import jakarta.servlet.http.HttpServletRequest;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseCookie;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.annotation.*;

import static edu.wif3006.auth.AuthRefused.Reason.*;

/** REST API for Module 1: authentication, workspaces, members, RBAC, invite codes, and activity log. */
@RestController
@RequestMapping("/api")
class AuthController {
    private final JdbcAuthStore store;
    private final Clock clock;

    AuthController(JdbcAuthStore store, Clock clock) {
        this.store = store;
        this.clock = clock;
    }

    record RegisterRequest(String username, String email, String displayName, String password) {}
    record LoginRequest(String usernameOrEmail, String password) {}
    record WorkspaceRequest(String id, String name) {}
    record RenameRequest(String name) {}
    record AddMemberRequest(String userId, Role role) {}
    record RoleRequest(Role role) {}
    record CreateInviteRequest(Role targetRole, Integer maxUses, Integer expiresInHours) {}
    record JoinInviteRequest(String code) {}

    record UserView(String id, String username, String email, String displayName) {
        static UserView from(User u) {
            return new UserView(u.id(), u.username(), u.email(), u.displayName());
        }
    }

    record MemberView(String userId, String username, String displayName, Role role, Instant joinedAt) {}

    record WorkspaceView(String id, String name, boolean archived, String createdBy, Instant createdAt,
                         Role currentRole, List<MemberView> members) {}

    record AuthView(String token, UserView user, String activeWorkspaceId, List<WorkspaceView> workspaces) {}

    record Problem(String code, String message) {}

    // UC-1.1: Register & Log In
    @PostMapping("/auth/register")
    ResponseEntity<AuthView> register(@RequestBody RegisterRequest input) {
        AuthView view = store.mutate(clock, hub -> {
            String cleanUser = input.username() == null ? "" : input.username().trim().toLowerCase(Locale.ROOT);
            String id = cleanUser.isBlank() ? UUID.randomUUID().toString() : cleanUser;
            hub.register(id, input.username(), input.email(), input.displayName(), input.password());
            Session session = hub.login(id, input.password());
            return buildAuthView(hub, session, true);
        });
        return ResponseEntity.status(HttpStatus.CREATED)
                .header(HttpHeaders.SET_COOKIE, sessionCookie(view.token(), Duration.ofHours(24)).toString())
                .body(view);
    }

    @PostMapping("/auth/login")
    ResponseEntity<AuthView> login(@RequestBody LoginRequest input) {
        AuthView view = store.mutate(clock, hub -> {
            Session session = hub.login(input.usernameOrEmail(), input.password());
            return buildAuthView(hub, session, true);
        });
        return ResponseEntity.ok()
                .header(HttpHeaders.SET_COOKIE, sessionCookie(view.token(), Duration.ofHours(24)).toString())
                .body(view);
    }

    @GetMapping("/auth/me")
    AuthView me(HttpServletRequest request) {
        String token = requireToken(request);
        return store.read(clock, hub -> buildAuthView(hub, hub.authenticate(token), false));
    }

    @PostMapping("/auth/logout")
    ResponseEntity<Void> logout(HttpServletRequest request) {
        AuthConfig.extractToken(request).ifPresent(token ->
                store.mutate(clock, hub -> {
                    if (hub.findSession(token).isPresent()) {
                        hub.logout(token);
                    }
                    return null;
                }));
        return ResponseEntity.noContent()
                .header(HttpHeaders.SET_COOKIE, sessionCookie("", Duration.ZERO).toString())
                .build();
    }

    // UC-1.2: Workspaces & Members
    @GetMapping("/workspaces")
    List<WorkspaceView> listWorkspaces(HttpServletRequest request) {
        String token = requireToken(request);
        return store.read(clock, hub -> {
            String userId = hub.authenticate(token).userId();
            return hub.listWorkspacesForUser(userId).stream()
                    .map(ws -> toWorkspaceView(hub, ws, userId))
                    .toList();
        });
    }

    @PostMapping("/workspaces")
    @ResponseStatus(HttpStatus.CREATED)
    WorkspaceView createWorkspace(HttpServletRequest request, @RequestBody WorkspaceRequest input) {
        String token = requireToken(request);
        return store.mutate(clock, hub -> {
            Session session = hub.authenticate(token);
            String id = (input.id() == null || input.id().isBlank())
                    ? UUID.randomUUID().toString()
                    : input.id().trim().toLowerCase(Locale.ROOT);
            Workspace ws = hub.createWorkspace(session.userId(), id, input.name());
            hub.switchWorkspace(token, ws.id());
            return toWorkspaceView(hub, ws, session.userId());
        });
    }

    @GetMapping("/workspaces/{id}")
    WorkspaceView getWorkspace(HttpServletRequest request, @PathVariable String id) {
        String token = requireToken(request);
        return store.read(clock, hub -> {
            String userId = hub.authenticate(token).userId();
            return toWorkspaceView(hub, hub.getWorkspace(userId, id), userId);
        });
    }

    @PutMapping("/workspaces/{id}")
    WorkspaceView renameWorkspace(HttpServletRequest request, @PathVariable String id,
                                  @RequestBody RenameRequest input) {
        String token = requireToken(request);
        return store.mutate(clock, hub -> {
            String userId = hub.authenticate(token).userId();
            return toWorkspaceView(hub, hub.renameWorkspace(userId, id, input.name()), userId);
        });
    }

    @PutMapping("/workspaces/{id}/archive")
    WorkspaceView archiveWorkspace(HttpServletRequest request, @PathVariable String id) {
        String token = requireToken(request);
        return store.mutate(clock, hub -> {
            String userId = hub.authenticate(token).userId();
            return toWorkspaceView(hub, hub.archiveWorkspace(userId, id), userId);
        });
    }

    @PostMapping("/workspaces/{id}/switch")
    AuthView switchWorkspace(HttpServletRequest request, @PathVariable String id) {
        String token = requireToken(request);
        return store.mutate(clock, hub -> buildAuthView(hub, hub.switchWorkspace(token, id), false));
    }

    @GetMapping("/workspaces/{id}/members")
    List<MemberView> listMembers(HttpServletRequest request, @PathVariable String id) {
        String token = requireToken(request);
        return store.read(clock, hub -> {
            String userId = hub.authenticate(token).userId();
            return toWorkspaceView(hub, hub.getWorkspace(userId, id), userId).members();
        });
    }

    @PostMapping("/workspaces/{id}/members")
    @ResponseStatus(HttpStatus.CREATED)
    WorkspaceView addMember(HttpServletRequest request, @PathVariable String id,
                            @RequestBody AddMemberRequest input) {
        String token = requireToken(request);
        return store.mutate(clock, hub -> {
            String actorId = hub.authenticate(token).userId();
            String targetId = resolveUserId(hub, input.userId());
            return toWorkspaceView(hub, hub.addMember(actorId, id, targetId, input.role()), actorId);
        });
    }

    // UC-1.3: RBAC
    @PutMapping("/workspaces/{id}/members/{userId}/role")
    WorkspaceView changeRole(HttpServletRequest request, @PathVariable String id,
                             @PathVariable String userId, @RequestBody RoleRequest input) {
        String token = requireToken(request);
        return store.mutate(clock, hub -> {
            String actorId = hub.authenticate(token).userId();
            return toWorkspaceView(hub, hub.changeRole(actorId, id, userId, input.role()), actorId);
        });
    }

    @DeleteMapping("/workspaces/{id}/members/{userId}")
    WorkspaceView removeMember(HttpServletRequest request, @PathVariable String id, @PathVariable String userId) {
        String token = requireToken(request);
        return store.mutate(clock, hub -> {
            String actorId = hub.authenticate(token).userId();
            return toWorkspaceView(hub, hub.removeMember(actorId, id, userId), actorId);
        });
    }

    // UC-1.4: Invite Code Join Workflow
    @GetMapping("/workspaces/{id}/invites")
    List<Invite> listInvites(HttpServletRequest request, @PathVariable String id) {
        String token = requireToken(request);
        return store.read(clock, hub -> hub.listInvites(hub.authenticate(token).userId(), id));
    }

    @PostMapping("/workspaces/{id}/invites")
    @ResponseStatus(HttpStatus.CREATED)
    Invite createInvite(HttpServletRequest request, @PathVariable String id,
                        @RequestBody CreateInviteRequest input) {
        String token = requireToken(request);
        Role targetRole = input.targetRole() == null ? Role.MEMBER : input.targetRole();
        int maxUses = input.maxUses() == null ? 5 : input.maxUses();
        int hours = input.expiresInHours() == null ? 72 : input.expiresInHours();
        return store.mutate(clock, hub -> hub.createInvite(
                hub.authenticate(token).userId(), id, targetRole, maxUses, Duration.ofHours(hours)));
    }

    @DeleteMapping("/workspaces/{id}/invites/{code}")
    Invite revokeInvite(HttpServletRequest request, @PathVariable String id, @PathVariable String code) {
        String token = requireToken(request);
        return store.mutate(clock, hub -> hub.revokeInvite(hub.authenticate(token).userId(), id, code));
    }

    @PostMapping("/invites/join")
    WorkspaceView joinByInvite(HttpServletRequest request, @RequestBody JoinInviteRequest input) {
        String token = requireToken(request);
        return store.mutate(clock, hub -> {
            String userId = hub.authenticate(token).userId();
            Workspace ws = hub.joinByInvite(userId, input.code());
            hub.switchWorkspace(token, ws.id());
            return toWorkspaceView(hub, ws, userId);
        });
    }

    // UC-1.5: Workspace Activity Log
    @GetMapping("/workspaces/{id}/activity")
    List<ActivityEntry> activityLog(HttpServletRequest request, @PathVariable String id,
                                    @RequestParam(required = false) String actorId,
                                    @RequestParam(required = false) String actionType,
                                    @RequestParam(required = false) Instant from,
                                    @RequestParam(required = false) Instant to) {
        String token = requireToken(request);
        return store.read(clock, hub ->
                hub.activityLog(hub.authenticate(token).userId(), id, actorId, actionType, from, to));
    }

    @ExceptionHandler(AuthRefused.class)
    ResponseEntity<Problem> handleRefused(AuthRefused refused) {
        HttpStatus status = switch (refused.reason()) {
            case INVALID_INPUT -> HttpStatus.BAD_REQUEST;
            case INVALID_CREDENTIALS, UNAUTHENTICATED, SESSION_EXPIRED -> HttpStatus.UNAUTHORIZED;
            case FORBIDDEN, NOT_MEMBER -> HttpStatus.FORBIDDEN;
            case WORKSPACE_NOT_FOUND, USER_NOT_FOUND, INVITE_NOT_FOUND -> HttpStatus.NOT_FOUND;
            case DUPLICATE_USER, ALREADY_MEMBER, WORKSPACE_ARCHIVED, LAST_OWNER_PROTECTED,
                 INVITE_EXPIRED, INVITE_REVOKED, INVITE_EXHAUSTED -> HttpStatus.CONFLICT;
        };
        return ResponseEntity.status(status).body(new Problem(refused.reason().name(), refused.getMessage()));
    }

    @ExceptionHandler({HttpMessageNotReadableException.class, IllegalArgumentException.class})
    ResponseEntity<Problem> handleBadRequest(Exception ex) {
        return ResponseEntity.badRequest().body(new Problem(INVALID_INPUT.name(), "Invalid request payload."));
    }

    private static String requireToken(HttpServletRequest request) {
        return AuthConfig.extractToken(request)
                .orElseThrow(() -> new AuthRefused(UNAUTHENTICATED, "Authentication is required."));
    }

    private static String resolveUserId(AuthWorkspaceHub hub, String idOrUsername) {
        if (idOrUsername == null || idOrUsername.isBlank()) {
            throw new AuthRefused(INVALID_INPUT, "User ID or username is required.");
        }
        String key = idOrUsername.trim();
        if (hub.findUser(key).isPresent()) {
            return key;
        }
        return hub.allUsers().stream()
                .filter(u -> u.username().equalsIgnoreCase(key) || u.email().equalsIgnoreCase(key))
                .map(User::id)
                .findFirst()
                .orElse(key);
    }

    private static AuthView buildAuthView(AuthWorkspaceHub hub, Session session, boolean includeToken) {
        User user = hub.findUser(session.userId()).orElseThrow();
        Map<String, User> users = hub.allUsers().stream().collect(Collectors.toMap(User::id, u -> u));
        List<WorkspaceView> workspaces = hub.listWorkspacesForUser(user.id()).stream()
                .map(ws -> toWorkspaceView(users, ws, user.id()))
                .toList();
        return new AuthView(includeToken ? session.token() : null, UserView.from(user), session.activeWorkspaceId(), workspaces);
    }

    private static WorkspaceView toWorkspaceView(AuthWorkspaceHub hub, Workspace ws, String viewerId) {
        Map<String, User> users = hub.allUsers().stream().collect(Collectors.toMap(User::id, u -> u));
        return toWorkspaceView(users, ws, viewerId);
    }

    private static WorkspaceView toWorkspaceView(Map<String, User> users, Workspace ws, String viewerId) {
        List<MemberView> members = ws.members().stream()
                .map(m -> {
                    User u = users.get(m.userId());
                    return new MemberView(m.userId(), u == null ? m.userId() : u.username(),
                            u == null ? m.userId() : u.displayName(), m.role(), m.joinedAt());
                })
                .toList();
        Role role = ws.membershipOf(viewerId).map(AuthWorkspaceHub.Membership::role).orElse(null);
        return new WorkspaceView(ws.id(), ws.name(), ws.archived(), ws.createdBy(), ws.createdAt(), role, members);
    }

    private static ResponseCookie sessionCookie(String token, Duration maxAge) {
        return ResponseCookie.from(AuthConfig.SESSION_COOKIE, token)
                .path("/")
                .httpOnly(true)
                .sameSite("Lax")
                .maxAge(maxAge)
                .build();
    }
}
