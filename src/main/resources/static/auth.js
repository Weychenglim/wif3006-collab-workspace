const state = {
    auth: null,
    invites: [],
    activity: [],
    lastWorkspaceId: null,
    knownActors: new Map()
};

const timeFormat = new Intl.DateTimeFormat("en-MY", { dateStyle: "medium", timeStyle: "short" });
let pendingConfirm = null;
let openConfirm = () => {};

function formatTime(iso) {
    return iso ? timeFormat.format(new Date(iso)) : "";
}

const el = (id) => document.getElementById(id);

function setStatus(message, tone = "") {
    const node = el("status");
    node.textContent = message;
    if (tone) {
        node.dataset.tone = tone;
    } else {
        delete node.dataset.tone;
    }
}

async function api(path, options = {}) {
    const response = await fetch(path, {
        headers: { "Content-Type": "application/json", ...(options.headers || {}) },
        ...options
    });
    if (response.status === 204) {
        return null;
    }
    const text = await response.text();
    let payload = null;
    if (text) {
        try {
            payload = JSON.parse(text);
        } catch {
            payload = null;
        }
    }
    if (!response.ok) {
        const error = new Error(payload?.message || response.statusText);
        error.code = payload?.code || "ERROR";
        error.status = response.status;
        throw error;
    }
    return payload;
}

function initialsOf(name) {
    return (name || "?").trim().split(/\s+/).slice(0, 2).map((p) => p[0]?.toUpperCase() || "").join("") || "?";
}

function activeWorkspace() {
    if (!state.auth) return null;
    return state.auth.workspaces.find((w) => w.id === state.auth.activeWorkspaceId) || state.auth.workspaces[0] || null;
}

function isAdminRole(role) {
    return role === "OWNER" || role === "ADMIN";
}

async function refreshSession() {
    try {
        state.auth = await api("/api/auth/me");
        await loadWorkspaceDetails();
    } catch (err) {
        if (err.status === 401) {
            state.auth = null;
            state.invites = [];
            state.activity = [];
            state.lastWorkspaceId = null;
            state.knownActors.clear();
        } else {
            setStatus(err.message, "danger");
        }
    }
    render();
}

async function loadWorkspaceDetails() {
    const ws = activeWorkspace();
    if (!ws) {
        state.lastWorkspaceId = null;
        state.invites = [];
        state.activity = [];
        state.knownActors.clear();
        return;
    }
    if (state.lastWorkspaceId !== ws.id) {
        el("filter-actor").value = "";
        el("filter-action").value = "";
        el("filter-from").value = "";
        el("filter-to").value = "";
        state.knownActors.clear();
        state.lastWorkspaceId = ws.id;
    }
    if (!isAdminRole(ws.currentRole)) {
        state.invites = [];
        state.activity = [];
        return;
    }
    const actor = el("filter-actor").value;
    const action = el("filter-action").value;
    const fromVal = el("filter-from").value;
    const toVal = el("filter-to").value;
    if (fromVal && toVal && new Date(fromVal) > new Date(toVal)) {
        throw new Error("'From' time must be earlier than or equal to 'To' time.");
    }
    const params = new URLSearchParams();
    if (actor) params.set("actorId", actor);
    if (action) params.set("actionType", action);
    if (fromVal) params.set("from", new Date(fromVal).toISOString());
    if (toVal) params.set("to", new Date(toVal).toISOString());
    const query = params.toString() ? `?${params}` : "";
    const [invites, activity] = await Promise.all([
        api(`/api/workspaces/${encodeURIComponent(ws.id)}/invites`),
        api(`/api/workspaces/${encodeURIComponent(ws.id)}/activity${query}`)
    ]);
    state.invites = invites;
    state.activity = activity;
    const membersById = new Map(ws.members.map((m) => [m.userId, m]));
    for (const entry of activity) {
        if (!entry.actorId) continue;
        const member = membersById.get(entry.actorId);
        state.knownActors.set(
            entry.actorId,
            member ? `${member.displayName} (@${member.username})` : `@${entry.actorId} (former)`
        );
    }
}

function render() {
    const authed = Boolean(state.auth);
    el("guest-view").hidden = authed;
    el("app-view").hidden = !authed;
    el("rail-workspaces").hidden = !authed;
    el("rail-account").hidden = !authed;

    if (!authed) {
        el("header-actions").hidden = true;
        el("page-subtitle").textContent =
            "Sign in or create an account to manage workspaces, roles, invites, and activity.";
        return;
    }

    const user = state.auth.user;
    const ws = activeWorkspace();
    el("user-initials").textContent = initialsOf(user.displayName);
    el("user-name").textContent = user.displayName;
    el("user-role").textContent = ws ? `${ws.name} (${ws.currentRole})` : "No active workspace";

    const select = el("workspace-select");
    select.replaceChildren();
    for (const item of state.auth.workspaces) {
        const option = document.createElement("option");
        option.value = item.id;
        option.textContent = item.archived ? `${item.name} (Archived)` : item.name;
        option.selected = ws && item.id === ws.id;
        select.appendChild(option);
    }

    el("no-workspace-panel").hidden = Boolean(ws);
    el("members-panel").hidden = !ws;
    el("header-actions").hidden = !ws;

    if (!ws) {
        el("archived-notice").hidden = true;
        el("invites-panel").hidden = true;
        el("activity-panel").hidden = true;
        el("page-subtitle").textContent = `Signed in as ${user.displayName} (@${user.username}).`;
        return;
    }

    const isOwner = ws.currentRole === "OWNER";
    const isAdmin = isAdminRole(ws.currentRole);
    const editable = !ws.archived;
    const ownerCount = ws.members.filter((m) => m.role === "OWNER").length;
    const soleOwner = isOwner && ownerCount <= 1;

    el("page-subtitle").textContent = `Managing workspace "${ws.name}" as ${user.displayName} (${ws.currentRole}).`;
    el("archived-notice").hidden = !ws.archived;
    el("rename-ws-btn").hidden = !(isOwner && editable);
    el("archive-ws-btn").hidden = !(isOwner && editable);
    el("leave-ws-btn").hidden = !editable;
    el("leave-ws-btn").disabled = soleOwner;
    el("leave-ws-btn").title = soleOwner ? "Assign another OWNER before leaving." : "";
    el("open-add-member").hidden = !(isAdmin && editable);
    el("ws-meta").textContent = `${ws.members.length} member(s) · Workspace ID: ${ws.id}`;

    renderMembers(ws, user.id, isOwner, isAdmin, editable);
    el("invites-panel").hidden = !isAdmin;
    el("activity-panel").hidden = !isAdmin;
    if (isAdmin) {
        el("open-create-invite").hidden = !editable;
        renderInvites(ws, editable);
        renderActivity(ws);
    }
}

function renderMembers(ws, currentUserId, isOwner, isAdmin, editable) {
    const body = el("members-body");
    body.replaceChildren();
    for (const m of ws.members) {
        const tr = document.createElement("tr");

        const nameTd = document.createElement("td");
        nameTd.textContent = m.displayName + (m.userId === currentUserId ? " (you)" : "");
        const userTd = document.createElement("td");
        userTd.textContent = `@${m.username}`;

        const roleTd = document.createElement("td");
        const badge = document.createElement("span");
        badge.className = "ui-badge";
        if (m.role === "OWNER") badge.dataset.tone = "success";
        if (m.role === "GUEST") badge.dataset.tone = "warning";
        badge.textContent = m.role;
        roleTd.appendChild(badge);

        const actionsTd = document.createElement("td");
        const wrap = document.createElement("div");
        wrap.className = "inline-actions";
        const canManageThisTarget = editable && (isOwner || (isAdmin && (m.role === "MEMBER" || m.role === "GUEST")));

        if (canManageThisTarget) {
            const roleSelect = document.createElement("select");
            roleSelect.setAttribute("aria-label", `Role for ${m.displayName}`);
            const allowedRoles = isOwner ? ["OWNER", "ADMIN", "MEMBER", "GUEST"] : ["MEMBER", "GUEST"];
            for (const r of allowedRoles) {
                const opt = document.createElement("option");
                opt.value = r;
                opt.textContent = r;
                opt.selected = r === m.role;
                roleSelect.appendChild(opt);
            }
            roleSelect.addEventListener("change", () => updateMemberRole(ws.id, m.userId, roleSelect.value));
            wrap.appendChild(roleSelect);

            if (m.userId !== currentUserId) {
                const removeBtn = document.createElement("button");
                removeBtn.type = "button";
                removeBtn.className = "ui-button--danger ui-button--compact";
                removeBtn.textContent = "Remove";
                removeBtn.addEventListener("click", () => {
                    openConfirm({
                        title: "Remove member?",
                        message: `Remove ${m.displayName} (@${m.username}) from "${ws.name}"?`,
                        confirmLabel: "Remove member",
                        onConfirm: () => removeMember(ws.id, m.userId)
                    });
                });
                wrap.appendChild(removeBtn);
            }
        }
        actionsTd.appendChild(wrap);
        tr.append(nameTd, userTd, roleTd, actionsTd);
        body.appendChild(tr);
    }
}

function renderInvites(ws, editable) {
    el("invites-empty").hidden = state.invites.length > 0;
    el("invites-table-wrap").hidden = state.invites.length === 0;
    const body = el("invites-body");
    body.replaceChildren();

    const now = Date.now();
    for (const inv of state.invites) {
        const tr = document.createElement("tr");
        const expired = new Date(inv.expiresAt).getTime() < now;
        const exhausted = inv.usedCount >= inv.maxUses;
        const active = !inv.revoked && !expired && !exhausted;

        const codeTd = document.createElement("td");
        const codeEl = document.createElement("code");
        codeEl.textContent = inv.code;
        codeTd.appendChild(codeEl);

        const roleTd = document.createElement("td");
        roleTd.textContent = inv.targetRole;

        const usageTd = document.createElement("td");
        usageTd.textContent = `${inv.usedCount} / ${inv.maxUses}`;

        const expTd = document.createElement("td");
        expTd.textContent = formatTime(inv.expiresAt);

        const statusTd = document.createElement("td");
        const badge = document.createElement("span");
        badge.className = "ui-badge";
        if (active) {
            badge.dataset.tone = "success";
            badge.textContent = "ACTIVE";
        } else {
            badge.dataset.tone = "danger";
            badge.textContent = inv.revoked ? "REVOKED" : (expired ? "EXPIRED" : "EXHAUSTED");
        }
        statusTd.appendChild(badge);

        const actionTd = document.createElement("td");
        if (active && editable) {
            const wrap = document.createElement("div");
            wrap.className = "inline-actions";
            const copyBtn = document.createElement("button");
            copyBtn.type = "button";
            copyBtn.className = "ui-button--compact";
            copyBtn.textContent = "Copy";
            copyBtn.addEventListener("click", async () => {
                try {
                    await navigator.clipboard?.writeText(inv.code);
                    setStatus(`Copied ${inv.code}.`, "success");
                } catch {
                    setStatus(`Invite code: ${inv.code}`, "success");
                }
            });
            const revokeBtn = document.createElement("button");
            revokeBtn.type = "button";
            revokeBtn.className = "ui-button--danger ui-button--compact";
            revokeBtn.textContent = "Revoke";
            revokeBtn.addEventListener("click", () => {
                openConfirm({
                    title: "Revoke invite code?",
                    message: `Revoke ${inv.code}? It will no longer allow new members to join.`,
                    confirmLabel: "Revoke invite",
                    onConfirm: () => revokeInvite(ws.id, inv.code)
                });
            });
            wrap.append(copyBtn, revokeBtn);
            actionTd.appendChild(wrap);
        }
        tr.append(codeTd, roleTd, usageTd, expTd, statusTd, actionTd);
        body.appendChild(tr);
    }
}

function renderActivity(ws) {
    const actorSelect = el("filter-actor");
    const prevActor = actorSelect.value;
    actorSelect.replaceChildren(new Option("All actors", ""));
    const currentIds = new Set();
    for (const m of ws.members) {
        currentIds.add(m.userId);
        actorSelect.appendChild(new Option(`${m.displayName} (@${m.username})`, m.userId));
    }
    for (const [actorId, label] of state.knownActors.entries()) {
        if (!currentIds.has(actorId)) {
            actorSelect.appendChild(new Option(label, actorId));
        }
    }
    if (prevActor && Array.from(actorSelect.options).some((opt) => opt.value === prevActor)) {
        actorSelect.value = prevActor;
    }

    el("activity-empty").hidden = state.activity.length > 0;
    el("activity-table-wrap").hidden = state.activity.length === 0;
    const body = el("activity-body");
    body.replaceChildren();

    for (const entry of state.activity) {
        const tr = document.createElement("tr");
        const timeTd = document.createElement("td");
        timeTd.textContent = formatTime(entry.occurredAt);
        const actorTd = document.createElement("td");
        actorTd.textContent = entry.actorId;
        const actionTd = document.createElement("td");
        const badge = document.createElement("span");
        badge.className = "ui-badge";
        badge.textContent = entry.actionType;
        actionTd.appendChild(badge);
        const targetTd = document.createElement("td");
        targetTd.textContent = entry.targetId || "";
        const detailsTd = document.createElement("td");
        detailsTd.textContent = entry.details || "";
        tr.append(timeTd, actorTd, actionTd, targetTd, detailsTd);
        body.appendChild(tr);
    }
}

async function updateMemberRole(wsId, userId, role) {
    try {
        await api(`/api/workspaces/${encodeURIComponent(wsId)}/members/${encodeURIComponent(userId)}/role`, {
            method: "PUT",
            body: JSON.stringify({ role })
        });
        await refreshSession();
        setStatus(`Updated ${userId} to ${role}.`, "success");
    } catch (err) {
        await refreshSession();
        setStatus(err.message, "danger");
    }
}

async function removeMember(wsId, userId, message = `Removed ${userId} from workspace.`) {
    await api(`/api/workspaces/${encodeURIComponent(wsId)}/members/${encodeURIComponent(userId)}`, {
        method: "DELETE"
    });
    await refreshSession();
    setStatus(message, "success");
}

async function revokeInvite(wsId, code) {
    await api(`/api/workspaces/${encodeURIComponent(wsId)}/invites/${encodeURIComponent(code)}`, {
        method: "DELETE"
    });
    await refreshSession();
    setStatus(`Revoked invite ${code}.`, "success");
}

function wireDialog(dialogId, formId, errorId, onSubmit) {
    const dialog = el(dialogId);
    const form = el(formId);
    const errorNode = el(errorId);
    dialog.querySelectorAll("[data-close]").forEach((btn) =>
        btn.addEventListener("click", () => {
            dialog.close();
        }));
    dialog.addEventListener("close", () => {
        errorNode.textContent = "";
        form.reset();
    });
    form.addEventListener("submit", async (event) => {
        event.preventDefault();
        errorNode.textContent = "";
        try {
            await onSubmit(new FormData(form), dialog, form);
            dialog.close();
            form.reset();
        } catch (err) {
            errorNode.textContent = err.message;
        }
    });
    return dialog;
}

document.addEventListener("DOMContentLoaded", () => {
    document.querySelectorAll("[data-demo]").forEach((btn) => {
        btn.addEventListener("click", () => {
            el("login-id").value = btn.dataset.demo;
            el("login-password").value = "password123";
        });
    });

    el("login-form").addEventListener("submit", async (event) => {
        event.preventDefault();
        el("login-error").textContent = "";
        const data = Object.fromEntries(new FormData(event.target));
        try {
            state.auth = await api("/api/auth/login", { method: "POST", body: JSON.stringify(data) });
            await loadWorkspaceDetails();
            render();
            setStatus(`Signed in as ${state.auth.user.displayName}.`, "success");
        } catch (err) {
            el("login-error").textContent = err.message;
        }
    });

    el("register-form").addEventListener("submit", async (event) => {
        event.preventDefault();
        el("register-error").textContent = "";
        const data = Object.fromEntries(new FormData(event.target));
        try {
            state.auth = await api("/api/auth/register", { method: "POST", body: JSON.stringify(data) });
            event.target.reset();
            await loadWorkspaceDetails();
            render();
            setStatus(`Welcome, ${state.auth.user.displayName}!`, "success");
        } catch (err) {
            el("register-error").textContent = err.message;
        }
    });

    el("logout-btn").addEventListener("click", async () => {
        try {
            await api("/api/auth/logout", { method: "POST" });
            state.auth = null;
            state.invites = [];
            state.activity = [];
            state.lastWorkspaceId = null;
            state.knownActors.clear();
            render();
            setStatus("Signed out.");
        } catch (err) {
            setStatus(err.message, "danger");
        }
    });

    el("workspace-select").addEventListener("change", async (event) => {
        try {
            state.auth = await api(`/api/workspaces/${encodeURIComponent(event.target.value)}/switch`, { method: "POST" });
            await loadWorkspaceDetails();
            render();
            setStatus(`Switched to ${activeWorkspace()?.name}.`, "success");
        } catch (err) {
            setStatus(err.message, "danger");
        }
    });

    const newWsDialog = wireDialog("new-ws-dialog", "new-ws-form", "new-ws-error", async (fd) => {
        const ws = await api("/api/workspaces", {
            method: "POST",
            body: JSON.stringify({ name: fd.get("name") })
        });
        await refreshSession();
        setStatus(`Created workspace "${ws.name}".`, "success");
    });
    el("open-new-ws").addEventListener("click", () => newWsDialog.showModal());
    el("empty-new-ws").addEventListener("click", () => newWsDialog.showModal());

    const renameDialog = wireDialog("rename-ws-dialog", "rename-ws-form", "rename-ws-error", async (fd) => {
        const ws = activeWorkspace();
        await api(`/api/workspaces/${encodeURIComponent(ws.id)}`, {
            method: "PUT",
            body: JSON.stringify({ name: fd.get("name") })
        });
        await refreshSession();
        setStatus("Workspace renamed.", "success");
    });
    el("rename-ws-btn").addEventListener("click", () => {
        el("rename-ws-form").elements.name.value = activeWorkspace()?.name || "";
        renameDialog.showModal();
    });

    const archiveDialog = wireDialog("archive-dialog", "archive-form", "archive-error", async () => {
        const ws = activeWorkspace();
        await api(`/api/workspaces/${encodeURIComponent(ws.id)}/archive`, { method: "PUT" });
        await refreshSession();
        setStatus(`Archived "${ws.name}".`, "warning");
    });
    el("archive-ws-btn").addEventListener("click", () => {
        const ws = activeWorkspace();
        el("archive-message").textContent = `Archive "${ws?.name}"? It will become read-only for all members.`;
        archiveDialog.showModal();
    });

    const confirmDialog = wireDialog("confirm-dialog", "confirm-form", "confirm-error", async () => {
        if (pendingConfirm) await pendingConfirm();
    });
    confirmDialog.addEventListener("close", () => {
        pendingConfirm = null;
    });
    openConfirm = ({ title, message, confirmLabel, onConfirm }) => {
        el("confirm-title").textContent = title;
        el("confirm-message").textContent = message;
        el("confirm-submit").textContent = confirmLabel;
        pendingConfirm = onConfirm;
        confirmDialog.showModal();
    };

    el("leave-ws-btn").addEventListener("click", () => {
        const ws = activeWorkspace();
        if (!ws || el("leave-ws-btn").disabled) return;
        openConfirm({
            title: "Leave workspace?",
            message: `Leave "${ws.name}"? You will need a new invite or admin action to rejoin.`,
            confirmLabel: "Leave workspace",
            onConfirm: () => removeMember(ws.id, state.auth.user.id, `Left "${ws.name}".`)
        });
    });

    const joinDialog = wireDialog("join-dialog", "join-form", "join-error", async (fd) => {
        const ws = await api("/api/invites/join", {
            method: "POST",
            body: JSON.stringify({ code: fd.get("code") })
        });
        await refreshSession();
        setStatus(`Joined "${ws.name}" as ${ws.currentRole}.`, "success");
    });
    el("open-join").addEventListener("click", () => joinDialog.showModal());
    el("empty-join-ws").addEventListener("click", () => joinDialog.showModal());

    const addMemberDialog = wireDialog("add-member-dialog", "add-member-form", "add-member-error", async (fd) => {
        const ws = activeWorkspace();
        await api(`/api/workspaces/${encodeURIComponent(ws.id)}/members`, {
            method: "POST",
            body: JSON.stringify({ userId: fd.get("userId"), role: fd.get("role") })
        });
        await refreshSession();
        setStatus("Member added.", "success");
    });
    el("open-add-member").addEventListener("click", () => {
        const ws = activeWorkspace();
        const allowed = ws?.currentRole === "OWNER"
            ? ["MEMBER", "GUEST", "ADMIN", "OWNER"]
            : ["MEMBER", "GUEST"];
        el("add-member-role").replaceChildren(...allowed.map((r) => new Option(r, r)));
        addMemberDialog.showModal();
    });

    const inviteDialog = wireDialog("invite-dialog", "invite-form", "invite-error", async (fd) => {
        const ws = activeWorkspace();
        const invite = await api(`/api/workspaces/${encodeURIComponent(ws.id)}/invites`, {
            method: "POST",
            body: JSON.stringify({
                targetRole: fd.get("targetRole"),
                maxUses: Number(fd.get("maxUses")),
                expiresInHours: Number(fd.get("expiresInHours"))
            })
        });
        await refreshSession();
        setStatus(`Generated invite code: ${invite.code}`, "success");
    });
    el("open-create-invite").addEventListener("click", () => inviteDialog.showModal());

    el("refresh-activity").addEventListener("click", async () => {
        try {
            await loadWorkspaceDetails();
            render();
            setStatus("");
        } catch (err) {
            setStatus(err.message, "danger");
        }
    });

    el("reset-activity").addEventListener("click", async () => {
        el("filter-actor").value = "";
        el("filter-action").value = "";
        el("filter-from").value = "";
        el("filter-to").value = "";
        try {
            await loadWorkspaceDetails();
            render();
            setStatus("Activity filters reset.");
        } catch (err) {
            setStatus(err.message, "danger");
        }
    });

    refreshSession();
});
