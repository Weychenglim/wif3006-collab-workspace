package edu.wif3006.auth;

import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.regex.Pattern;

import static edu.wif3006.auth.AuthRefused.Reason.*;

/**
 * Pure-Java domain hub for Module 1 (Workspace &amp; User Management), shared directly
 * between Spring Boot and OSGi bundles with zero framework imports.
 */
public final class AuthWorkspaceHub {
    private static final int MIN_PASSWORD_LENGTH = 6;
    private static final Pattern USERNAME_PATTERN = Pattern.compile("^[a-z0-9._-]{2,64}$");
    private static final String INVITE_ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";
    private static final SecureRandom RANDOM = new SecureRandom();

    public record User(String id, String username, String email, String displayName,
                       String passwordHash, Instant createdAt) {}

    public record Session(String token, String userId, String activeWorkspaceId,
                          Instant createdAt, Instant expiresAt, boolean revoked) {}

    public record Membership(String userId, Role role, Instant joinedAt) {}

    public record Workspace(String id, String name, boolean archived, String createdBy,
                            Instant createdAt, List<Membership> members) {
        public Workspace {
            members = List.copyOf(members);
        }

        public Optional<Membership> membershipOf(String userId) {
            return members.stream().filter(m -> m.userId().equals(userId)).findFirst();
        }
    }

    public record Invite(String code, String workspaceId, Role targetRole, String createdBy,
                         Instant createdAt, Instant expiresAt, int maxUses, int usedCount, boolean revoked) {}

    public record ActivityEntry(long seq, String workspaceId, String actorId, String actionType,
                                String targetId, String details, Instant occurredAt) {}

    public record HubState(List<User> users, List<Workspace> workspaces, List<Session> sessions,
                           List<Invite> invites, List<ActivityEntry> activityLog) {
        public HubState {
            users = List.copyOf(users);
            workspaces = List.copyOf(workspaces);
            sessions = List.copyOf(sessions);
            invites = List.copyOf(invites);
            activityLog = List.copyOf(activityLog);
        }
    }

    private final Map<String, User> users = new LinkedHashMap<>();
    private final Map<String, String> userIdByUsername = new LinkedHashMap<>();
    private final Map<String, String> userIdByEmail = new LinkedHashMap<>();
    private final Map<String, MutableWorkspace> workspaces = new LinkedHashMap<>();
    private final Map<String, Session> sessions = new LinkedHashMap<>();
    private final Map<String, Invite> invites = new LinkedHashMap<>();
    private final List<ActivityEntry> activityLog = new ArrayList<>();
    private final Clock clock;
    private final Duration sessionTtl;
    private long nextActivitySeq = 1;

    private static final class MutableWorkspace {
        final String id;
        String name;
        boolean archived;
        final String createdBy;
        final Instant createdAt;
        final Map<String, Membership> members = new LinkedHashMap<>();

        MutableWorkspace(String id, String name, boolean archived, String createdBy, Instant createdAt) {
            this.id = id;
            this.name = name;
            this.archived = archived;
            this.createdBy = createdBy;
            this.createdAt = createdAt;
        }

        Workspace snapshot() {
            return new Workspace(id, name, archived, createdBy, createdAt, List.copyOf(members.values()));
        }
    }

    public AuthWorkspaceHub(Clock clock) {
        this(clock, Duration.ofHours(24));
    }

    public AuthWorkspaceHub(Clock clock, Duration sessionTtl) {
        this.clock = Objects.requireNonNull(clock, "clock");
        if (sessionTtl == null || sessionTtl.isNegative() || sessionTtl.isZero()) {
            throw new IllegalArgumentException("Session TTL must be positive.");
        }
        this.sessionTtl = sessionTtl;
    }

    public synchronized HubState snapshot() {
        List<Workspace> wsSnapshots = workspaces.values().stream().map(MutableWorkspace::snapshot).toList();
        return new HubState(List.copyOf(users.values()), wsSnapshots, List.copyOf(sessions.values()),
                List.copyOf(invites.values()), List.copyOf(activityLog));
    }

    public synchronized void restore(HubState state) {
        users.clear();
        userIdByUsername.clear();
        userIdByEmail.clear();
        workspaces.clear();
        sessions.clear();
        invites.clear();
        activityLog.clear();
        nextActivitySeq = 1;

        for (User user : state.users()) {
            users.put(user.id(), user);
            userIdByUsername.put(normalizeKey(user.username()), user.id());
            userIdByEmail.put(normalizeKey(user.email()), user.id());
        }
        for (Workspace ws : state.workspaces()) {
            MutableWorkspace mutable = new MutableWorkspace(ws.id(), ws.name(), ws.archived(), ws.createdBy(), ws.createdAt());
            for (Membership member : ws.members()) {
                mutable.members.put(member.userId(), member);
            }
            workspaces.put(ws.id(), mutable);
        }
        for (Session session : state.sessions()) {
            sessions.put(session.token(), session);
        }
        for (Invite invite : state.invites()) {
            invites.put(normalizeCode(invite.code()), invite);
        }
        for (ActivityEntry entry : state.activityLog()) {
            activityLog.add(entry);
            if (entry.seq() >= nextActivitySeq) {
                nextActivitySeq = entry.seq() + 1;
            }
        }
    }

    // UC-1.1: Register & Log In
    public synchronized User register(String id, String username, String email, String displayName, String rawPassword) {
        String cleanId = requireMaxLength(requireNonBlank(id, "User ID is required."), 128, "User ID");
        String cleanUsername = normalizeKey(requireNonBlank(username, "Username is required."));
        if (!USERNAME_PATTERN.matcher(cleanUsername).matches()) {
            throw new AuthRefused(INVALID_INPUT,
                    "Username must be 2-64 characters using lowercase letters, digits, '.', '_', or '-'.");
        }
        String cleanEmail = requireMaxLength(normalizeKey(requireNonBlank(email, "Email is required.")), 160, "Email");
        int at = cleanEmail.indexOf('@');
        if (at <= 0 || at >= cleanEmail.length() - 1) {
            throw new AuthRefused(INVALID_INPUT, "A valid email address is required.");
        }
        String cleanDisplay = requireMaxLength(requireNonBlank(displayName, "Display name is required."), 120, "Display name");
        if (rawPassword == null || rawPassword.length() < MIN_PASSWORD_LENGTH) {
            throw new AuthRefused(INVALID_INPUT, "Password must be at least " + MIN_PASSWORD_LENGTH + " characters.");
        }
        if (users.containsKey(cleanId) || userIdByUsername.containsKey(cleanUsername) || userIdByEmail.containsKey(cleanEmail)) {
            throw new AuthRefused(DUPLICATE_USER, "An account with that username, email, or ID already exists.");
        }
        User user = new User(cleanId, cleanUsername, cleanEmail, cleanDisplay, PasswordHasher.hash(rawPassword), clock.instant());
        users.put(cleanId, user);
        userIdByUsername.put(cleanUsername, cleanId);
        userIdByEmail.put(cleanEmail, cleanId);
        return user;
    }

    public synchronized Session login(String usernameOrEmail, String rawPassword) {
        String key = normalizeKey(requireNonBlank(usernameOrEmail, "Username or email is required."));
        if (rawPassword == null || rawPassword.isBlank()) {
            throw new AuthRefused(INVALID_INPUT, "Password is required.");
        }
        String userId = userIdByUsername.getOrDefault(key, userIdByEmail.get(key));
        User user = userId == null ? null : users.get(userId);
        if (user == null || !PasswordHasher.verify(rawPassword, user.passwordHash())) {
            throw new AuthRefused(INVALID_CREDENTIALS, "Invalid username/email or password.");
        }
        String activeWorkspaceId = firstWorkspaceIdForUser(user.id());
        Instant now = clock.instant();
        Session session = new Session(generateToken(), user.id(), activeWorkspaceId, now, now.plus(sessionTtl), false);
        sessions.put(session.token(), session);
        if (activeWorkspaceId != null) {
            recordActivity(activeWorkspaceId, user.id(), "USER_LOGGED_IN", user.id(), "Signed in");
        }
        return session;
    }

    public synchronized Session authenticate(String token) {
        if (token == null || token.isBlank()) {
            throw new AuthRefused(UNAUTHENTICATED, "Authentication is required.");
        }
        Session session = sessions.get(token.trim());
        if (session == null || session.revoked()) {
            throw new AuthRefused(UNAUTHENTICATED, "Session is invalid or signed out.");
        }
        if (clock.instant().isAfter(session.expiresAt())) {
            throw new AuthRefused(SESSION_EXPIRED, "Session has expired.");
        }
        return session;
    }

    public synchronized void logout(String token) {
        if (token == null || token.isBlank()) {
            throw new AuthRefused(UNAUTHENTICATED, "Authentication is required.");
        }
        Session existing = sessions.get(token.trim());
        if (existing == null) {
            throw new AuthRefused(UNAUTHENTICATED, "Session does not exist.");
        }
        if (!existing.revoked()) {
            sessions.put(existing.token(), new Session(existing.token(), existing.userId(), existing.activeWorkspaceId(),
                    existing.createdAt(), existing.expiresAt(), true));
            if (existing.activeWorkspaceId() != null && workspaces.containsKey(existing.activeWorkspaceId())) {
                recordActivity(existing.activeWorkspaceId(), existing.userId(), "USER_LOGGED_OUT", existing.userId(), "Signed out");
            }
        }
    }

    // UC-1.2: Manage Workspaces & Members
    public synchronized Workspace createWorkspace(String actorId, String workspaceId, String name) {
        requireUser(actorId);
        String cleanId = requireMaxLength(requireNonBlank(workspaceId, "Workspace ID is required."), 128, "Workspace ID");
        String cleanName = requireMaxLength(requireNonBlank(name, "Workspace name is required."), 120, "Workspace name");
        if (workspaces.containsKey(cleanId)) {
            throw new AuthRefused(INVALID_INPUT, "Workspace already exists: " + cleanId);
        }
        Instant now = clock.instant();
        MutableWorkspace ws = new MutableWorkspace(cleanId, cleanName, false, actorId, now);
        ws.members.put(actorId, new Membership(actorId, Role.OWNER, now));
        workspaces.put(cleanId, ws);
        recordActivity(cleanId, actorId, "WORKSPACE_CREATED", cleanId, cleanName);
        return ws.snapshot();
    }

    public synchronized List<Workspace> listWorkspacesForUser(String actorId) {
        requireUser(actorId);
        return workspaces.values().stream()
                .filter(ws -> ws.members.containsKey(actorId))
                .map(MutableWorkspace::snapshot)
                .toList();
    }

    public synchronized Workspace getWorkspace(String actorId, String workspaceId) {
        requireUser(actorId);
        MutableWorkspace ws = requireWorkspace(workspaceId);
        requireMembership(ws, actorId);
        return ws.snapshot();
    }

    public synchronized Workspace renameWorkspace(String actorId, String workspaceId, String newName) {
        MutableWorkspace ws = requireActiveWorkspace(workspaceId);
        authorize(actorId, workspaceId, Permission.MANAGE_WORKSPACE);
        String cleanName = requireMaxLength(requireNonBlank(newName, "Workspace name is required."), 120, "Workspace name");
        String previous = ws.name;
        ws.name = cleanName;
        recordActivity(workspaceId, actorId, "WORKSPACE_RENAMED", workspaceId, previous + " -> " + cleanName);
        return ws.snapshot();
    }

    public synchronized Workspace archiveWorkspace(String actorId, String workspaceId) {
        MutableWorkspace ws = requireWorkspace(workspaceId);
        authorize(actorId, workspaceId, Permission.MANAGE_WORKSPACE);
        if (!ws.archived) {
            ws.archived = true;
            recordActivity(workspaceId, actorId, "WORKSPACE_ARCHIVED", workspaceId, ws.name);
        }
        return ws.snapshot();
    }

    public synchronized Session switchWorkspace(String token, String workspaceId) {
        Session current = authenticate(token);
        MutableWorkspace ws = requireWorkspace(workspaceId);
        requireMembership(ws, current.userId());
        Session updated = new Session(current.token(), current.userId(), workspaceId,
                current.createdAt(), current.expiresAt(), false);
        sessions.put(updated.token(), updated);
        return updated;
    }

    public synchronized Workspace addMember(String actorId, String workspaceId, String targetUserId, Role role) {
        if (role == null) {
            throw new AuthRefused(INVALID_INPUT, "Role is required.");
        }
        MutableWorkspace ws = requireActiveWorkspace(workspaceId);
        Role actorRole = authorize(actorId, workspaceId, Permission.MANAGE_MEMBERS);
        if (!actorRole.canManageTarget(role)) {
            throw new AuthRefused(FORBIDDEN, actorRole + " cannot assign role " + role + ".");
        }
        requireUser(targetUserId);
        if (ws.members.containsKey(targetUserId)) {
            throw new AuthRefused(ALREADY_MEMBER, targetUserId + " is already a member of this workspace.");
        }
        ws.members.put(targetUserId, new Membership(targetUserId, role, clock.instant()));
        recordActivity(workspaceId, actorId, "MEMBER_ADDED", targetUserId, "Role: " + role);
        return ws.snapshot();
    }

    public synchronized Workspace removeMember(String actorId, String workspaceId, String targetUserId) {
        MutableWorkspace ws = requireActiveWorkspace(workspaceId);
        Membership actor = requireMembership(ws, actorId);
        Membership target = ws.members.get(targetUserId);
        if (target == null) {
            throw new AuthRefused(NOT_MEMBER, targetUserId + " is not a member of this workspace.");
        }
        boolean selfLeave = actorId.equals(targetUserId);
        if (!selfLeave) {
            if (!actor.role().has(Permission.MANAGE_MEMBERS) || !actor.role().canManageTarget(target.role())) {
                throw new AuthRefused(FORBIDDEN, "You do not have permission to remove " + targetUserId + ".");
            }
        }
        if (target.role() == Role.OWNER && ownerCount(ws) <= 1) {
            throw new AuthRefused(LAST_OWNER_PROTECTED, "A workspace must keep at least one OWNER.");
        }
        ws.members.remove(targetUserId);
        reassignSessionsLeavingWorkspace(targetUserId, workspaceId);
        recordActivity(workspaceId, actorId, selfLeave ? "MEMBER_LEFT" : "MEMBER_REMOVED", targetUserId,
                "Former role: " + target.role());
        return ws.snapshot();
    }

    // UC-1.3: Role-Based Access Control (RBAC)
    public synchronized Role authorize(String actorId, String workspaceId, Permission permission) {
        if (permission == null) {
            throw new AuthRefused(INVALID_INPUT, "Permission is required.");
        }
        MutableWorkspace ws = requireWorkspace(workspaceId);
        Membership member = requireMembership(ws, actorId);
        if (!member.role().has(permission)) {
            throw new AuthRefused(FORBIDDEN, member.role() + " lacks permission " + permission + ".");
        }
        return member.role();
    }

    public synchronized Workspace changeRole(String actorId, String workspaceId, String targetUserId, Role newRole) {
        if (newRole == null) {
            throw new AuthRefused(INVALID_INPUT, "Target role is required.");
        }
        MutableWorkspace ws = requireActiveWorkspace(workspaceId);
        Role actorRole = requireMembership(ws, actorId).role();
        Membership target = ws.members.get(targetUserId);
        if (target == null) {
            throw new AuthRefused(NOT_MEMBER, targetUserId + " is not a member of this workspace.");
        }
        boolean allowed = actorRole.has(Permission.MANAGE_ROLES)
                || (actorRole == Role.ADMIN && actorRole.canManageTarget(target.role()) && actorRole.canManageTarget(newRole));
        if (!allowed) {
            throw new AuthRefused(FORBIDDEN, actorRole + " cannot change " + target.role() + " to " + newRole + ".");
        }
        if (target.role() == Role.OWNER && newRole != Role.OWNER && ownerCount(ws) <= 1) {
            throw new AuthRefused(LAST_OWNER_PROTECTED, "Cannot demote the sole OWNER of a workspace.");
        }
        ws.members.put(targetUserId, new Membership(targetUserId, newRole, target.joinedAt()));
        if (target.role() != newRole) {
            recordActivity(workspaceId, actorId, "ROLE_CHANGED", targetUserId, target.role() + " -> " + newRole);
        }
        return ws.snapshot();
    }

    // UC-1.4: Invite Code Join Workflow (new)
    public synchronized Invite createInvite(String actorId, String workspaceId, Role targetRole, int maxUses, Duration ttl) {
        MutableWorkspace ws = requireActiveWorkspace(workspaceId);
        authorize(actorId, workspaceId, Permission.MANAGE_INVITES);
        if (targetRole != Role.MEMBER && targetRole != Role.GUEST) {
            throw new AuthRefused(INVALID_INPUT, "Invite codes can only grant MEMBER or GUEST role.");
        }
        if (maxUses < 1) {
            throw new AuthRefused(INVALID_INPUT, "maxUses must be at least 1.");
        }
        if (ttl == null || ttl.isNegative() || ttl.isZero()) {
            throw new AuthRefused(INVALID_INPUT, "Invite expiry duration must be positive.");
        }
        Instant now = clock.instant();
        String code = generateUniqueInviteCode();
        Invite invite = new Invite(code, ws.id, targetRole, actorId, now, now.plus(ttl), maxUses, 0, false);
        invites.put(code, invite);
        recordActivity(workspaceId, actorId, "INVITE_CREATED", code,
                "Role: " + targetRole + ", maxUses: " + maxUses);
        return invite;
    }

    public synchronized List<Invite> listInvites(String actorId, String workspaceId) {
        requireWorkspace(workspaceId);
        authorize(actorId, workspaceId, Permission.MANAGE_INVITES);
        return invites.values().stream()
                .filter(inv -> inv.workspaceId().equals(workspaceId))
                .toList();
    }

    public synchronized Invite revokeInvite(String actorId, String workspaceId, String code) {
        requireWorkspace(workspaceId);
        authorize(actorId, workspaceId, Permission.MANAGE_INVITES);
        String key = normalizeCode(requireNonBlank(code, "Invite code is required."));
        Invite existing = invites.get(key);
        if (existing == null || !existing.workspaceId().equals(workspaceId)) {
            throw new AuthRefused(INVITE_NOT_FOUND, "Invite code not found: " + code);
        }
        Invite updated = new Invite(existing.code(), existing.workspaceId(), existing.targetRole(), existing.createdBy(),
                existing.createdAt(), existing.expiresAt(), existing.maxUses(), existing.usedCount(), true);
        invites.put(key, updated);
        if (!existing.revoked()) {
            recordActivity(workspaceId, actorId, "INVITE_REVOKED", existing.code(), "Revoked invite code");
        }
        return updated;
    }

    public synchronized Workspace joinByInvite(String actorId, String code) {
        requireUser(actorId);
        String key = normalizeCode(requireNonBlank(code, "Invite code is required."));
        Invite invite = invites.get(key);
        if (invite == null) {
            throw new AuthRefused(INVITE_NOT_FOUND, "Invite code does not exist.");
        }
        if (invite.revoked()) {
            throw new AuthRefused(INVITE_REVOKED, "Invite code has been revoked.");
        }
        Instant now = clock.instant();
        if (now.isAfter(invite.expiresAt())) {
            throw new AuthRefused(INVITE_EXPIRED, "Invite code has expired.");
        }
        MutableWorkspace ws = requireActiveWorkspace(invite.workspaceId());
        if (ws.members.containsKey(actorId)) {
            throw new AuthRefused(ALREADY_MEMBER, "You are already a member of this workspace.");
        }
        if (invite.usedCount() >= invite.maxUses()) {
            throw new AuthRefused(INVITE_EXHAUSTED, "Invite code has reached its usage limit.");
        }
        Invite used = new Invite(invite.code(), invite.workspaceId(), invite.targetRole(), invite.createdBy(),
                invite.createdAt(), invite.expiresAt(), invite.maxUses(), invite.usedCount() + 1, false);
        invites.put(key, used);
        ws.members.put(actorId, new Membership(actorId, invite.targetRole(), now));
        recordActivity(ws.id, actorId, "MEMBER_JOINED_VIA_INVITE", invite.code(),
                "Joined as " + invite.targetRole());
        return ws.snapshot();
    }

    // UC-1.5: Workspace Activity Log (new)
    public synchronized List<ActivityEntry> activityLog(String actorId, String workspaceId,
                                                        String filterActorId, String filterActionType,
                                                        Instant from, Instant to) {
        requireWorkspace(workspaceId);
        authorize(actorId, workspaceId, Permission.VIEW_ACTIVITY_LOG);
        String actorFilter = filterActorId == null || filterActorId.isBlank() ? null : filterActorId.trim();
        String actionFilter = filterActionType == null || filterActionType.isBlank()
                ? null : filterActionType.trim().toUpperCase(Locale.ROOT);
        return activityLog.stream()
                .filter(e -> e.workspaceId().equals(workspaceId))
                .filter(e -> actorFilter == null || e.actorId().equals(actorFilter))
                .filter(e -> actionFilter == null || e.actionType().equalsIgnoreCase(actionFilter))
                .filter(e -> from == null || !e.occurredAt().isBefore(from))
                .filter(e -> to == null || !e.occurredAt().isAfter(to))
                .sorted(Comparator.comparingLong(ActivityEntry::seq).reversed())
                .toList();
    }

    public synchronized Optional<User> findUser(String userId) {
        return Optional.ofNullable(users.get(userId));
    }

    public synchronized Optional<Workspace> findWorkspace(String workspaceId) {
        MutableWorkspace ws = workspaces.get(workspaceId);
        return ws == null ? Optional.empty() : Optional.of(ws.snapshot());
    }

    public synchronized Optional<Invite> findInvite(String code) {
        return code == null ? Optional.empty() : Optional.ofNullable(invites.get(normalizeCode(code)));
    }

    public synchronized Optional<Session> findSession(String token) {
        return token == null ? Optional.empty() : Optional.ofNullable(sessions.get(token.trim()));
    }

    public synchronized List<User> allUsers() {
        return List.copyOf(users.values());
    }

    private User requireUser(String userId) {
        if (userId == null || userId.isBlank()) {
            throw new AuthRefused(INVALID_INPUT, "User ID is required.");
        }
        User user = users.get(userId.trim());
        if (user == null) {
            throw new AuthRefused(USER_NOT_FOUND, "User not found: " + userId);
        }
        return user;
    }

    private MutableWorkspace requireWorkspace(String workspaceId) {
        if (workspaceId == null || workspaceId.isBlank()) {
            throw new AuthRefused(INVALID_INPUT, "Workspace ID is required.");
        }
        MutableWorkspace ws = workspaces.get(workspaceId.trim());
        if (ws == null) {
            throw new AuthRefused(WORKSPACE_NOT_FOUND, "Workspace not found: " + workspaceId);
        }
        return ws;
    }

    private MutableWorkspace requireActiveWorkspace(String workspaceId) {
        MutableWorkspace ws = requireWorkspace(workspaceId);
        if (ws.archived) {
            throw new AuthRefused(WORKSPACE_ARCHIVED, "This workspace is archived and read-only.");
        }
        return ws;
    }

    private static Membership requireMembership(MutableWorkspace ws, String userId) {
        if (userId == null || userId.isBlank()) {
            throw new AuthRefused(UNAUTHENTICATED, "User ID is required.");
        }
        Membership member = ws.members.get(userId);
        if (member == null) {
            throw new AuthRefused(NOT_MEMBER, userId + " is not a member of workspace " + ws.id + ".");
        }
        return member;
    }

    private static long ownerCount(MutableWorkspace ws) {
        return ws.members.values().stream().filter(m -> m.role() == Role.OWNER).count();
    }

    private String firstWorkspaceIdForUser(String userId) {
        return workspaces.values().stream()
                .filter(ws -> ws.members.containsKey(userId))
                .map(ws -> ws.id)
                .findFirst()
                .orElse(null);
    }

    private void reassignSessionsLeavingWorkspace(String userId, String removedWorkspaceId) {
        String replacement = firstWorkspaceIdForUser(userId);
        for (Map.Entry<String, Session> entry : sessions.entrySet()) {
            Session s = entry.getValue();
            if (s.userId().equals(userId) && removedWorkspaceId.equals(s.activeWorkspaceId())) {
                entry.setValue(new Session(s.token(), s.userId(), replacement, s.createdAt(), s.expiresAt(), s.revoked()));
            }
        }
    }

    private void recordActivity(String workspaceId, String actorId, String actionType, String targetId, String details) {
        activityLog.add(new ActivityEntry(nextActivitySeq++, workspaceId, actorId, actionType, targetId, details, clock.instant()));
    }

    private static String requireNonBlank(String value, String message) {
        if (value == null || value.isBlank()) {
            throw new AuthRefused(INVALID_INPUT, message);
        }
        return value.trim();
    }

    private static String requireMaxLength(String value, int max, String label) {
        if (value.length() > max) {
            throw new AuthRefused(INVALID_INPUT, label + " must be at most " + max + " characters.");
        }
        return value;
    }

    private static String normalizeKey(String value) {
        return value.trim().toLowerCase(Locale.ROOT);
    }

    private static String normalizeCode(String code) {
        return code.trim().toUpperCase(Locale.ROOT);
    }

    private static String generateToken() {
        byte[] bytes = new byte[24];
        RANDOM.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private String generateUniqueInviteCode() {
        String code;
        do {
            code = "JOIN-" + randomBlock(4) + "-" + randomBlock(4);
        } while (invites.containsKey(code));
        return code;
    }

    private static String randomBlock(int length) {
        StringBuilder sb = new StringBuilder(length);
        for (int i = 0; i < length; i++) {
            sb.append(INVITE_ALPHABET.charAt(RANDOM.nextInt(INVITE_ALPHABET.length())));
        }
        return sb.toString();
    }
}
