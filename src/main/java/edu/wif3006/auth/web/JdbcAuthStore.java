package edu.wif3006.auth.web;

import edu.wif3006.auth.AuthWorkspaceHub;
import edu.wif3006.auth.AuthWorkspaceHub.ActivityEntry;
import edu.wif3006.auth.AuthWorkspaceHub.HubState;
import edu.wif3006.auth.AuthWorkspaceHub.Invite;
import edu.wif3006.auth.AuthWorkspaceHub.Membership;
import edu.wif3006.auth.AuthWorkspaceHub.Session;
import edu.wif3006.auth.AuthWorkspaceHub.User;
import edu.wif3006.auth.AuthWorkspaceHub.Workspace;
import edu.wif3006.auth.Role;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.function.Supplier;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/** JDBC + TransactionTemplate persistence for Module 1 (auth, workspaces, RBAC, invites, activity log). */
@Repository
public class JdbcAuthStore {
    private final JdbcTemplate jdbc;
    private final TransactionTemplate transaction;

    public JdbcAuthStore(JdbcTemplate jdbc, PlatformTransactionManager manager) {
        this.jdbc = jdbc;
        this.transaction = new TransactionTemplate(manager);
        this.transaction.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
    }

    public synchronized void seedIfEmpty(Supplier<HubState> seedSupplier) {
        transaction.executeWithoutResult(status -> {
            Integer count = jdbc.queryForObject("SELECT COUNT(*) FROM auth_workspace", Integer.class);
            if (count != null && count == 0) {
                HubState seed = seedSupplier.get();
                saveDiff(new HubState(List.of(), List.of(), List.of(), List.of(), List.of()), seed);
            }
        });
    }

    public synchronized <T> T read(Clock clock, Function<AuthWorkspaceHub, T> query) {
        return transaction.execute(status -> {
            AuthWorkspaceHub hub = new AuthWorkspaceHub(clock);
            hub.restore(loadState(false));
            return query.apply(hub);
        });
    }

    public synchronized <T> T mutate(Clock clock, Function<AuthWorkspaceHub, T> action) {
        return transaction.execute(status -> {
            // shortcut: reloads full auth state per transaction; split into targeted queries if workspace count or activity log grows large
            HubState before = loadState(true);
            AuthWorkspaceHub hub = new AuthWorkspaceHub(clock);
            hub.restore(before);
            T result = action.apply(hub);
            saveDiff(before, hub.snapshot());
            return result;
        });
    }

    private HubState loadState(boolean lockForUpdate) {
        String lockClause = lockForUpdate ? " FOR UPDATE" : "";
        List<User> users = jdbc.query(
                "SELECT id, username, email, display_name, password_hash, created_at FROM auth_user ORDER BY created_at, id",
                (r, i) -> new User(r.getString("id"), r.getString("username"), r.getString("email"),
                        r.getString("display_name"), r.getString("password_hash"), instant(r, "created_at")));

        Map<String, List<Membership>> membersByWs = new LinkedHashMap<>();
        jdbc.query(
                "SELECT workspace_id, user_id, role, joined_at FROM auth_membership ORDER BY sort_order",
                r -> {
                    String wsId = r.getString("workspace_id");
                    membersByWs.computeIfAbsent(wsId, k -> new ArrayList<>())
                            .add(new Membership(r.getString("user_id"), Role.valueOf(r.getString("role")),
                                    instant(r, "joined_at")));
                });

        List<Workspace> workspaces = jdbc.query(
                "SELECT id, name, archived, created_by, created_at FROM auth_workspace ORDER BY sort_order" + lockClause,
                (r, i) -> {
                    String id = r.getString("id");
                    return new Workspace(id, r.getString("name"), r.getBoolean("archived"),
                            r.getString("created_by"), instant(r, "created_at"),
                            membersByWs.getOrDefault(id, List.of()));
                });

        List<Session> sessions = jdbc.query(
                "SELECT token, user_id, active_workspace_id, created_at, expires_at, revoked FROM auth_session",
                (r, i) -> new Session(r.getString("token"), r.getString("user_id"), r.getString("active_workspace_id"),
                        instant(r, "created_at"), instant(r, "expires_at"), r.getBoolean("revoked")));

        List<Invite> invites = jdbc.query(
                "SELECT code, workspace_id, target_role, created_by, created_at, expires_at, max_uses, used_count, revoked "
                        + "FROM auth_invite_code ORDER BY sort_order" + lockClause,
                (r, i) -> new Invite(r.getString("code"), r.getString("workspace_id"),
                        Role.valueOf(r.getString("target_role")), r.getString("created_by"),
                        instant(r, "created_at"), instant(r, "expires_at"),
                        r.getInt("max_uses"), r.getInt("used_count"), r.getBoolean("revoked")));

        List<ActivityEntry> activityLog = jdbc.query(
                "SELECT seq, workspace_id, actor_id, action_type, target_id, details, occurred_at "
                        + "FROM auth_activity_log ORDER BY seq",
                (r, i) -> new ActivityEntry(r.getLong("seq"), r.getString("workspace_id"), r.getString("actor_id"),
                        r.getString("action_type"), r.getString("target_id"), r.getString("details"),
                        instant(r, "occurred_at")));

        return new HubState(users, workspaces, sessions, invites, activityLog);
    }

    private void saveDiff(HubState before, HubState after) {
        Map<String, User> oldUsers = new LinkedHashMap<>();
        before.users().forEach(u -> oldUsers.put(u.id(), u));
        for (User u : after.users()) {
            if (!oldUsers.containsKey(u.id())) {
                jdbc.update("""
                        INSERT INTO auth_user (id, username, email, display_name, password_hash, created_at)
                        VALUES (?, ?, ?, ?, ?, ?)
                        """, u.id(), u.username(), u.email(), u.displayName(), u.passwordHash(), time(u.createdAt()));
            }
        }

        Map<String, Workspace> oldWorkspaces = new LinkedHashMap<>();
        before.workspaces().forEach(w -> oldWorkspaces.put(w.id(), w));
        for (Workspace w : after.workspaces()) {
            Workspace prev = oldWorkspaces.get(w.id());
            if (prev == null) {
                jdbc.update("""
                        INSERT INTO auth_workspace (id, name, archived, created_by, created_at)
                        VALUES (?, ?, ?, ?, ?)
                        """, w.id(), w.name(), w.archived(), w.createdBy(), time(w.createdAt()));
                insertMemberships(w.id(), w.members());
            } else {
                if (!prev.name().equals(w.name()) || prev.archived() != w.archived()) {
                    jdbc.update("UPDATE auth_workspace SET name = ?, archived = ? WHERE id = ?",
                            w.name(), w.archived(), w.id());
                }
                if (!prev.members().equals(w.members())) {
                    jdbc.update("DELETE FROM auth_membership WHERE workspace_id = ?", w.id());
                    insertMemberships(w.id(), w.members());
                }
            }
        }

        Map<String, Session> oldSessions = new LinkedHashMap<>();
        before.sessions().forEach(s -> oldSessions.put(s.token(), s));
        for (Session s : after.sessions()) {
            Session prev = oldSessions.get(s.token());
            if (prev == null) {
                jdbc.update("""
                        INSERT INTO auth_session (token, user_id, active_workspace_id, created_at, expires_at, revoked)
                        VALUES (?, ?, ?, ?, ?, ?)
                        """, s.token(), s.userId(), s.activeWorkspaceId(),
                        time(s.createdAt()), time(s.expiresAt()), s.revoked());
            } else if (!prev.equals(s)) {
                jdbc.update("UPDATE auth_session SET active_workspace_id = ?, revoked = ? WHERE token = ?",
                        s.activeWorkspaceId(), s.revoked(), s.token());
            }
        }

        Map<String, Invite> oldInvites = new LinkedHashMap<>();
        before.invites().forEach(inv -> oldInvites.put(inv.code(), inv));
        for (Invite inv : after.invites()) {
            Invite prev = oldInvites.get(inv.code());
            if (prev == null) {
                jdbc.update("""
                        INSERT INTO auth_invite_code
                        (code, workspace_id, target_role, created_by, created_at, expires_at, max_uses, used_count, revoked)
                        VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
                        """, inv.code(), inv.workspaceId(), inv.targetRole().name(), inv.createdBy(),
                        time(inv.createdAt()), time(inv.expiresAt()), inv.maxUses(), inv.usedCount(), inv.revoked());
            } else if (!prev.equals(inv)) {
                jdbc.update("UPDATE auth_invite_code SET used_count = ?, revoked = ? WHERE code = ?",
                        inv.usedCount(), inv.revoked(), inv.code());
            }
        }

        for (int i = before.activityLog().size(); i < after.activityLog().size(); i++) {
            ActivityEntry e = after.activityLog().get(i);
            jdbc.update("""
                    INSERT INTO auth_activity_log (workspace_id, actor_id, action_type, target_id, details, occurred_at)
                    VALUES (?, ?, ?, ?, ?, ?)
                    """, e.workspaceId(), e.actorId(), e.actionType(), e.targetId(), e.details(), time(e.occurredAt()));
        }
    }

    private void insertMemberships(String workspaceId, List<Membership> members) {
        for (Membership m : members) {
            jdbc.update("""
                    INSERT INTO auth_membership (workspace_id, user_id, role, joined_at)
                    VALUES (?, ?, ?, ?)
                    """, workspaceId, m.userId(), m.role().name(), time(m.joinedAt()));
        }
    }

    private static Instant instant(ResultSet r, String column) throws SQLException {
        OffsetDateTime value = r.getObject(column, OffsetDateTime.class);
        return value == null ? null : value.toInstant();
    }

    private static OffsetDateTime time(Instant instant) {
        return instant == null ? null : instant.atOffset(ZoneOffset.UTC);
    }
}
