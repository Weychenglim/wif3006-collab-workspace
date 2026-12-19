const byId = id => document.getElementById(id);
const acting = byId("acting");
const editForm = byId("edit-form");
const commentForm = byId("comment-form");
const timeFormat = new Intl.DateTimeFormat("en-MY", {dateStyle: "medium", timeStyle: "short"});
const statusTone = {DRAFT: "", IN_REVIEW: "warning", APPROVED: "success"};
const statusLabel = {DRAFT: "Draft", IN_REVIEW: "In review", APPROVED: "Approved"};
const actionLabel = {SUBMIT: "Submit for review", APPROVE: "Approve", REJECT: "Reject", REOPEN: "Reopen as draft"};
const actionDone = {SUBMIT: "Submitted for review.", APPROVE: "Document approved.", REOPEN: "Reopened as draft."};
let members = new Map();
let approverIds = [];
let roles = new Map();
let docs = [];
let doc;

function element(tag, text, className) {
    const node = document.createElement(tag);
    if (text !== undefined) node.textContent = text;
    if (className) node.className = className;
    return node;
}

function button(label, action, className) {
    const control = element("button", label, className);
    control.type = "button";
    control.addEventListener("click", action);
    return control;
}

function badge(text, tone) {
    const node = element("span", text, "ui-badge");
    if (tone) node.dataset.tone = tone;
    return node;
}

function spans(...texts) {
    return texts.map(text => element("span", text));
}

function muted(...texts) {
    return texts.map(text => element("span", text, "ui-help"));
}

function name(id) {
    return members.get(id) || id;
}

function when(instant) {
    return instant ? timeFormat.format(new Date(instant)) : "";
}

function status(message, error = false) {
    const node = byId("status");
    node.textContent = message;
    if (error) node.dataset.tone = "danger";
    else delete node.dataset.tone;
}

async function request(path, method = "GET", body) {
    const headers = {"X-Demo-User": acting.value};
    if (body !== undefined) headers["Content-Type"] = "application/json";
    const response = await fetch("/api/docs" + path, {method, headers, body: body === undefined ? undefined : JSON.stringify(body)});
    if (response.status === 204) return null;
    const result = await response.json();
    if (!response.ok) {
        const error = new Error(result.message || "The change could not be saved.");
        error.code = result.code;
        throw error;
    }
    return result;
}

function docPath(path = "") {
    return "/" + encodeURIComponent(doc.id) + path;
}

let busy = false;

async function change(action, message, errorNode) {
    if (busy) return false;
    busy = true;
    if (errorNode) errorNode.textContent = "";
    try {
        const result = await action();
        if (result) doc = result;
        await loadList();
        if (doc && !docs.some(d => d.id === doc.id)) doc = undefined;
        render();
        status(message);
        return true;
    } catch (error) {
        if (error.code !== "INVALID_INPUT") await reload();
        if (errorNode && errorNode.isConnected && !errorNode.closest("[hidden]")) errorNode.textContent = error.message;
        else status(error.message, true);
        return false;
    } finally {
        busy = false;
    }
}

async function reload() {
    await loadList();
    doc = doc && docs.some(d => d.id === doc.id) ? await request(docPath()) : undefined;
    render();
}

async function loadList() {
    const list = await request("");
    if (members.size === 0) {
        members = new Map(list.members.map(m => [m.id, m.displayName]));
        roles = new Map(list.members.map(m => [m.id, m.role]));
        approverIds = list.approverIds;
        for (const m of list.members) acting.add(new Option(m.displayName, m.id));
        acting.value = list.actingId;
    }
    docs = list.documents;
    renderList();
    renderActing();
}

function renderActing() {
    const id = acting.value;
    byId("acting-name").textContent = name(id);
    byId("acting-initials").textContent = name(id).split(/\s+/).map(p => p[0]).join("").slice(0, 2).toUpperCase();
    const guest = roles.get(id) === "GUEST";
    byId("acting-role").textContent = guest ? "Guest, view only" : approverIds.includes(id) ? "Member, approver" : "Member";
    byId("new-doc").hidden = guest;
    commentForm.hidden = guest;
}

function renderList() {
    const list = byId("doc-list");
    list.replaceChildren();
    for (const summary of docs) {
        const item = element("li", undefined, "doc-item");
        const open = button(summary.title, () => openDoc(summary.id), "ui-text-button");
        if (doc && doc.id === summary.id) open.setAttribute("aria-current", "true");
        item.append(open, element("span", "Owner: " + name(summary.ownerId), "ui-help"),
            badge(statusLabel[summary.status], statusTone[summary.status]));
        if (summary.awaitingReview) item.append(badge("Awaiting your review", "warning"));
        list.append(item);
    }
    byId("no-docs").hidden = docs.length > 0;
}

async function openDoc(id) {
    try {
        doc = await request("/" + encodeURIComponent(id));
        render();
        status("");
    } catch (error) {
        doc = undefined;
        render();
        status(error.message, true);
    }
}

function render() {
    renderList();
    byId("doc-detail").hidden = !doc;
    if (!doc) return;
    byId("doc-title").textContent = doc.title;
    const statusBadge = byId("doc-status");
    statusBadge.textContent = statusLabel[doc.status];
    if (statusTone[doc.status]) statusBadge.dataset.tone = statusTone[doc.status];
    else delete statusBadge.dataset.tone;

    const meta = ["Owner: " + name(doc.ownerId), "Version " + doc.revision];
    if (doc.submittedBy) meta.push("Submitted by " + name(doc.submittedBy));
    if (doc.approvedBy) meta.push("Approved by " + name(doc.approvedBy) + " on " + when(doc.approvedAt));
    if (!doc.canEdit) meta.push(doc.status === "DRAFT" ? "Read only" : "Locked while " + statusLabel[doc.status].toLowerCase());
    byId("doc-meta").replaceChildren(...spans(...meta));

    editForm.title.value = doc.title;
    editForm.content.value = doc.content;
    editForm.title.readOnly = editForm.content.readOnly = !doc.canEdit;
    byId("save-doc").hidden = !doc.canEdit;
    byId("delete-doc").hidden = !doc.owner;
    byId("edit-error").textContent = "";

    renderWorkflowActions();
    renderSharing();
    renderComments();
    renderVersions();
    renderWorkflow();
}

function renderWorkflowActions() {
    const bar = byId("workflow-actions");
    bar.replaceChildren();
    for (const action of doc.nextActions) {
        const className = action === "REJECT" ? "ui-button--danger" : "ui-button--primary";
        bar.append(button(actionLabel[action], () => runAction(action), className));
    }
    bar.hidden = doc.nextActions.length === 0;
}

function runAction(action) {
    if (action === "REJECT") {
        openDialog("reject-dialog");
        return;
    }
    change(() => request(docPath("/" + action.toLowerCase()), "POST"), actionDone[action]);
}

function renderSharing() {
    const list = byId("share-list");
    const owner = element("li", undefined, "row");
    owner.append(...spans(name(doc.ownerId)), ...muted("Owner"));
    list.replaceChildren(owner);
    for (const [memberId, access] of Object.entries(doc.permissions)) {
        const item = element("li", undefined, "row");
        item.append(...spans(name(memberId)), ...muted(access === "EDIT" ? "Can edit" : "Can view"));
        if (doc.owner) {
            item.append(button("Remove", () => change(() => request(docPath("/permissions/" + memberId), "DELETE"),
                "Access removed."), "ui-button--quiet ui-button--compact"));
        }
        list.append(item);
    }
    byId("manage-sharing").hidden = !doc.owner;
}

function renderComments() {
    const list = byId("comment-list");
    list.replaceChildren();
    for (const comment of doc.comments) {
        const item = element("li", undefined, "ui-stack comment");
        const head = element("div", undefined, "row");
        head.append(element("strong", name(comment.authorId)),
            ...muted("Version " + comment.versionNumber, when(comment.createdAt)));
        if (comment.resolved) head.append(badge("Resolved", "success"));
        const text = element("p", comment.text);
        const actions = element("div", undefined, "row");
        if (comment.authorId === acting.value && roles.get(acting.value) !== "GUEST") {
            actions.append(button("Edit", () => editComment(item, comment), "ui-button--quiet ui-button--compact"),
                button("Delete", () => change(() => request(docPath("/comments/" + comment.id), "DELETE"),
                    "Comment deleted."), "ui-button--quiet ui-button--compact"));
        }
        if (doc.owner) {
            actions.append(button(comment.resolved ? "Reopen" : "Resolve",
                () => change(() => request(docPath("/comments/" + comment.id + "/resolved"), "PUT",
                    {resolved: !comment.resolved}), "Comment updated."), "ui-button--quiet ui-button--compact"));
        }
        item.append(head, text, actions);
        list.append(item);
    }
    if (doc.comments.length === 0) list.append(element("li", "No comments yet.", "ui-help"));
}

function editComment(item, comment) {
    const form = element("form", undefined, "ui-stack");
    const field = element("textarea");
    field.value = comment.text;
    field.maxLength = 1000;
    field.setAttribute("aria-label", "Edit comment");
    const error = element("p", "", "ui-form-error");
    error.setAttribute("role", "alert");
    const save = element("button", "Save", "ui-button--primary ui-button--compact");
    form.append(field, error, save, button("Cancel", render, "ui-button--quiet ui-button--compact"));
    form.addEventListener("submit", event => {
        event.preventDefault();
        change(() => request(docPath("/comments/" + comment.id), "PUT", {text: field.value}), "Comment edited.", error);
    });
    item.replaceChildren(form);
    field.focus();
}

function renderVersions() {
    const list = byId("version-list");
    list.replaceChildren();
    for (const version of doc.versions) {
        const item = element("li", undefined, "row");
        item.append(element("strong", "v" + version.number),
            ...spans(version.title), ...muted(name(version.authorId), when(version.savedAt)));
        item.append(button("View", () => showVersion(version.number), "ui-button--quiet ui-button--compact"));
        if (version.number === doc.revision) item.append(badge("Current"));
        else if (doc.canEdit) {
            item.append(button("Restore", () => change(() => request(docPath("/versions/" + version.number + "/restore"), "POST"),
                "Version " + version.number + " restored as a new version."), "ui-button--quiet ui-button--compact"));
        }
        list.append(item);
    }
}

async function showVersion(number) {
    try {
        const version = await request(docPath("/versions/" + number));
        byId("version-heading").textContent = "Version " + version.number + ": " + version.title;
        byId("version-meta").textContent = "Saved by " + name(version.authorId) + " on " + when(version.savedAt);
        byId("version-content").textContent = version.content;
        byId("version-dialog").showModal();
    } catch (error) {
        status(error.message, true);
    }
}

function renderWorkflow() {
    const list = byId("workflow-list");
    list.replaceChildren();
    for (const event of [...doc.workflow].reverse()) {
        const item = element("li", undefined, "row");
        item.append(...spans(statusLabel[event.from] + " to " + statusLabel[event.to] + " by " + name(event.byId)
            + " on " + when(event.at)));
        if (event.reason) item.append(...muted("Reason: " + event.reason));
        list.append(item);
    }
    if (doc.workflow.length === 0) list.append(element("li", "No workflow changes yet.", "ui-help"));
}

function openDialog(id) {
    const dialog = byId(id);
    const form = dialog.querySelector("form");
    form.reset();
    dialog.querySelectorAll(".ui-form-error").forEach(node => node.textContent = "");
    dialog.showModal();
    return form;
}

document.querySelectorAll("[data-close]").forEach(control =>
    control.addEventListener("click", () => control.closest("dialog").close()));

function submitDialog(formId, errorId, action, message) {
    byId(formId).addEventListener("submit", async event => {
        event.preventDefault();
        const form = event.target;
        if (await change(() => action(form), message, byId(errorId))) form.closest("dialog").close();
    });
}

submitDialog("new-form", "new-error",
    form => request("", "POST", {title: form.title.value, content: form.content.value}), "Document created.");
submitDialog("share-form", "share-error",
    form => request(docPath("/permissions/" + form.member.value), "PUT", {access: form.access.value}), "Access saved.");
submitDialog("reject-form", "reject-error",
    form => request(docPath("/reject"), "POST", {reason: form.reason.value}), "Document rejected.");

byId("new-doc").addEventListener("click", () => openDialog("new-dialog"));

byId("manage-sharing").addEventListener("click", () => {
    const form = openDialog("share-dialog");
    form.member.replaceChildren();
    for (const [id, displayName] of members) {
        if (id !== doc.ownerId) form.member.add(new Option(displayName, id));
    }
});

byId("delete-doc").addEventListener("click", () => {
    const dialog = byId("confirm-dialog");
    dialog.returnValue = "";
    dialog.showModal();
});

byId("confirm-dialog").addEventListener("close", async () => {
    if (byId("confirm-dialog").returnValue !== "confirm") return;
    const removed = doc.id;
    await change(() => request("/" + encodeURIComponent(removed), "DELETE"), "Document deleted.");
});

editForm.addEventListener("submit", event => {
    event.preventDefault();
    change(() => request(docPath(), "PUT", {baseRevision: doc.revision, title: editForm.title.value,
        content: editForm.content.value}), "Saved as a new version.", byId("edit-error"));
});

commentForm.addEventListener("submit", async event => {
    event.preventDefault();
    if (await change(() => request(docPath("/comments"), "POST", {text: commentForm.text.value}),
        "Comment posted.", byId("comment-error"))) commentForm.reset();
});

acting.addEventListener("change", async () => {
    const openId = doc && doc.id;
    doc = undefined;
    await loadList();
    if (openId && docs.some(d => d.id === openId)) await openDoc(openId);
    else render();
    status("Now acting as " + name(acting.value) + ".");
});

loadList().then(() => status(""), error => status(error.message, true));
