const byId = id => document.getElementById(id);
const acting = byId("acting");
const postForm = byId("post-form");
const replyForm = byId("reply-form");
const searchForm = byId("search-form");
const timeFormat = new Intl.DateTimeFormat("en-MY", {dateStyle: "medium", timeStyle: "short"});
const REFRESH_MS = 5000;
let members = new Map();
let channels = [];
let channel;        // the open channel
let thread;         // the open thread
let editing;        // message being edited: {path, after}
let confirmAction;  // what the confirm dialog deletes

function element(tag, text, className) {
    const node = document.createElement(tag);
    if (text !== undefined) node.textContent = text;
    if (className) node.className = className;
    return node;
}

function button(label, action, className = "ui-button--quiet ui-button--compact") {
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
    const response = await fetch("/api" + path, {method, headers, body: body === undefined ? undefined : JSON.stringify(body)});
    if (response.status === 204) return null;
    const result = await response.json();
    if (!response.ok) {
        const error = new Error(result.message || "The change could not be saved.");
        error.code = result.code;
        throw error;
    }
    return result;
}

function channelPath(path = "") {
    return "/channels/" + encodeURIComponent(channel.id) + path;
}

// run a change, refresh, show errors in place
async function change(action, message, errorNode) {
    if (errorNode) errorNode.textContent = "";
    try {
        await action();
        await loadList();
        await route();
        if (thread && channel) await openThread(thread.parent.id);
        status(message);
        return true;
    } catch (error) {
        if (errorNode) errorNode.textContent = error.message;
        else status(error.message, true);
        return false;
    }
}

// UC-2.1 channel list
async function loadList() {
    const list = await request("/channels");
    if (members.size === 0) {
        members = new Map(list.members.map(m => [m.id, m.displayName]));
        for (const m of list.members) acting.add(new Option(m.displayName, m.id));
        acting.value = list.actingId;
    }
    channels = list.channels;
    byId("filter-caption").textContent = list.filters.length
        ? "Filters on: " + list.filters.join(", ") : "No message filters are on.";
    renderNav();
    renderActing();
}

function renderActing() {
    byId("acting-name").textContent = name(acting.value);
    byId("acting-initials").textContent = name(acting.value).split(/\s+/).map(p => p[0]).join("").slice(0, 2).toUpperCase();
}

function renderNav() {
    const nav = byId("channel-nav");
    nav.replaceChildren();
    for (const summary of channels) {
        const link = element("a", (summary.privateChannel ? "🔒 " : "# ") + summary.name);
        link.href = "#" + encodeURIComponent(summary.id);
        if (channel && channel.id === summary.id) link.setAttribute("aria-current", "page");
        nav.append(link);
    }
    byId("no-channels").hidden = channels.length > 0;
    byId("chat").hidden = channels.length === 0;
}

async function openChannel(id, resetThread = true) {
    try {
        channel = await request("/channels/" + encodeURIComponent(id));
        if (resetThread) thread = undefined;
        render();
    } catch (error) {
        channel = undefined;
        render();
        status(error.message, true);
    }
}

function render() {
    renderNav();
    byId("chat").hidden = !channel;
    byId("owner-actions").hidden = !(channel && channel.owner);
    byId("private-badge").hidden = !(channel && channel.privateChannel);
    byId("channel-title").textContent = channel ? "#" + channel.name : "Channel Messaging";
    byId("channel-description").textContent = channel ? channel.description : "";
    if (!channel) return;
    byId("manage-members").hidden = !channel.privateChannel;
    renderPinned();
    renderMessages();
    renderThread();
}

function messageItem(message, inThread) {
    const item = element("li", undefined, "message ui-stack");
    const head = element("div", undefined, "row");
    head.append(element("strong", name(message.authorId)), element("span", when(message.createdAt), "ui-help"));
    if (message.editedAt) head.append(element("span", "(edited)", "ui-help"));
    if (message.pinnedBy) head.append(badge("Pinned", "warning"));
    const actions = element("div", undefined, "row");
    if (!inThread) {
        const label = message.replyCount ? message.replyCount + (message.replyCount === 1 ? " reply" : " replies") : "Reply";
        actions.append(button(label, () => openThread(message.id)));
    }
    if (channel.owner && !message.parentId) {
        actions.append(message.pinnedBy
            ? button("Unpin", () => change(() => request(channelPath("/messages/" + message.id + "/pin"), "DELETE"), "Unpinned."))
            : button("Pin", () => change(() => request(channelPath("/messages/" + message.id + "/pin"), "PUT"), "Pinned as an announcement.")));
    }
    if (message.canEdit) actions.append(button("Edit", () => editMessage(message)));
    if (message.canDelete) {
        actions.append(button("Delete", () => askToDelete(message.parentId ? "Delete this reply?"
            : "Delete this message and its replies?", () => request(channelPath("/messages/" + message.id), "DELETE"),
            "Message deleted.")));
    }
    item.append(head, element("p", message.text, "message-text"), actions);
    return item;
}

function renderPinned() {
    const list = byId("pinned-list");
    list.replaceChildren();
    for (const message of channel.pinned) {
        const item = element("li", undefined, "ui-stack");
        item.append(element("p", message.text, "message-text"),
            element("span", name(message.authorId) + " · pinned " + when(message.pinnedAt), "ui-help"));
        list.append(item);
    }
    byId("pinned-panel").hidden = channel.pinned.length === 0;
}

function renderMessages() {
    const list = byId("message-list");
    list.replaceChildren(...channel.messages.map(m => messageItem(m, false)));
    byId("no-messages").hidden = channel.messages.length > 0;
}

// UC-2.2 threads
async function openThread(id) {
    try {
        thread = await request(channelPath("/messages/" + id + "/thread"));
    } catch (error) {
        thread = undefined;
        status(error.message, true);
    }
    renderThread();
}

function renderThread() {
    const panel = byId("thread-panel");
    panel.hidden = !thread;
    byId("chat").classList.toggle("with-thread", Boolean(thread));
    if (!thread) return;
    const parent = byId("thread-parent");
    parent.replaceChildren(messageItem({...thread.parent, replyCount: 0}, true));
    byId("reply-list").replaceChildren(...thread.replies.map(m => messageItem(m, true)));
    if (thread.replies.length === 0) byId("reply-list").append(element("li", "No replies yet.", "ui-help"));
}

// UC-2.5 search
async function search() {
    const query = searchForm.q.value.trim();
    if (query.length < 2) {
        status("Search for at least 2 characters.", true);
        return;
    }
    const params = new URLSearchParams({q: query});
    if (searchForm.here.checked && channel) params.set("channel", channel.id);
    try {
        const result = await request("/messages/search?" + params);
        const list = byId("hit-list");
        list.replaceChildren();
        for (const hit of result.hits) {
            const item = element("li", undefined, "ui-stack");
            const where = "#" + hit.channelName + (hit.message.parentId ? " · in a thread" : "");
            item.append(element("p", hit.message.text, "message-text"),
                element("span", name(hit.message.authorId) + " · " + where + " · " + when(hit.message.createdAt), "ui-help"));
            const actions = element("div", undefined, "row");
            actions.append(button("Open", () => openHit(hit)));
            item.append(actions);
            list.append(item);
        }
        if (result.hits.length === 0) list.append(element("li", "No messages match \"" + result.query + "\".", "ui-help"));
        byId("search-heading").textContent = result.hits.length + " result" + (result.hits.length === 1 ? "" : "s") + " for \"" + result.query + "\"";
        byId("search-results").hidden = false;
        status("");
    } catch (error) {
        status(error.message, true);
    }
}

async function openHit(hit) {
    byId("search-results").hidden = true;
    location.hash = encodeURIComponent(hit.channelId);
    await openChannel(hit.channelId);
    await openThread(hit.message.parentId || hit.message.id);
}

// dialogs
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

function askToDelete(message, action, done) {
    byId("confirm-message").textContent = message;
    confirmAction = {action, done};
    const dialog = byId("confirm-dialog");
    dialog.returnValue = "";
    dialog.showModal();
}

byId("confirm-dialog").addEventListener("close", async () => {
    if (byId("confirm-dialog").returnValue !== "confirm" || !confirmAction) return;
    const {action, done} = confirmAction;
    confirmAction = undefined;
    await change(action, done);
});

function editMessage(message) {
    editing = message;
    const form = openDialog("edit-dialog");
    form.text.value = message.text;
}

let channelDialogMode = "new";

byId("new-channel").addEventListener("click", () => {
    channelDialogMode = "new";
    byId("channel-dialog-heading").textContent = "New channel";
    byId("private-field").hidden = false;
    openDialog("channel-dialog");
});

byId("edit-channel").addEventListener("click", () => {
    channelDialogMode = "edit";
    byId("channel-dialog-heading").textContent = "Edit channel";
    byId("private-field").hidden = true;
    const form = openDialog("channel-dialog");
    form.name.value = channel.name;
    form.description.value = channel.description;
});

byId("channel-form").addEventListener("submit", async event => {
    event.preventDefault();
    const form = event.target;
    const body = {name: form.name.value, description: form.description.value};
    let created;
    const ok = await change(async () => {
        if (channelDialogMode === "new") {
            created = await request("/channels", "POST", {...body, privateChannel: form.privateChannel.checked});
        } else {
            await request(channelPath(), "PUT", body);
        }
    }, channelDialogMode === "new" ? "Channel created." : "Channel saved.", byId("channel-error"));
    if (!ok) return;
    form.closest("dialog").close();
    if (created) location.hash = encodeURIComponent(created.id);
});

byId("delete-channel").addEventListener("click", () => askToDelete("Delete #" + channel.name + " and all of its messages?",
    async () => {
        await request(channelPath(), "DELETE");
        channel = undefined;
        thread = undefined;
        history.replaceState(null, "", location.pathname);
    }, "Channel deleted."));

function renderMembers() {
    const list = byId("member-list");
    list.replaceChildren();
    for (const id of channel.memberIds) {
        const item = element("li", name(id) + (id === channel.ownerId ? " · Owner" : ""), "row");
        if (id !== channel.ownerId) {
            item.append(button("Remove", () => change(() => request(channelPath("/members/" + id), "DELETE"),
                "Member removed.", byId("members-error")).then(renderMembers)));
        }
        list.append(item);
    }
    const select = byId("members-form").member;
    select.replaceChildren();
    for (const [id, displayName] of members) {
        if (!channel.memberIds.includes(id)) select.add(new Option(displayName, id));
    }
    select.disabled = select.options.length === 0;
}

byId("manage-members").addEventListener("click", () => {
    openDialog("members-dialog");
    renderMembers();
});

byId("members-form").addEventListener("submit", async event => {
    event.preventDefault();
    const member = event.target.member.value;
    if (!member) return;
    await change(() => request(channelPath("/members/" + member), "PUT"), "Member added.", byId("members-error"));
    renderMembers();
});

byId("edit-form").addEventListener("submit", async event => {
    event.preventDefault();
    const form = event.target;
    if (await change(() => request(channelPath("/messages/" + editing.id), "PUT", {text: form.text.value}),
        "Message edited.", byId("edit-error"))) form.closest("dialog").close();
});

// posting
postForm.addEventListener("submit", async event => {
    event.preventDefault();
    if (await change(() => request(channelPath("/messages"), "POST", {text: postForm.text.value}),
        "Message sent.", byId("post-error"))) postForm.reset();
});

replyForm.addEventListener("submit", async event => {
    event.preventDefault();
    if (await change(() => request(channelPath("/messages/" + thread.parent.id + "/replies"), "POST",
        {text: replyForm.text.value}), "Reply sent.", byId("reply-error"))) replyForm.reset();
});

// Enter sends, Shift+Enter adds a line
for (const form of [postForm, replyForm]) {
    form.text.addEventListener("keydown", event => {
        if (event.key === "Enter" && !event.shiftKey) {
            event.preventDefault();
            form.requestSubmit();
        }
    });
}

searchForm.addEventListener("submit", event => {
    event.preventDefault();
    search();
});

byId("clear-search").addEventListener("click", () => {
    byId("search-results").hidden = true;
    searchForm.reset();
});

byId("close-thread").addEventListener("click", () => {
    thread = undefined;
    renderThread();
});

acting.addEventListener("change", async () => {
    thread = undefined;
    postForm.reset();
    replyForm.reset();
    document.querySelectorAll(".ui-form-error").forEach(node => node.textContent = "");
    byId("search-results").hidden = true;
    await loadList();
    await route();
    status("Now acting as " + name(acting.value) + ".");
});

// the URL hash picks the channel, so links and the back button work
async function route() {
    const wanted = decodeURIComponent(location.hash.slice(1));
    const target = channels.find(c => c.id === wanted) || channels[0];
    if (!target) {
        channel = undefined;
        render();
        return;
    }
    if (target.id !== wanted) history.replaceState(null, "", "#" + encodeURIComponent(target.id));
    await openChannel(target.id, !channel || channel.id !== target.id);
}

window.addEventListener("hashchange", route);

// pick up other members' messages without a reload, unless someone is typing or a dialog is open
setInterval(async () => {
    const busy = document.querySelector("dialog[open]") || [postForm.text, replyForm.text].includes(document.activeElement)
        && document.activeElement.value;
    if (!channel || busy || document.hidden) return;
    try {
        await loadList();
        await openChannel(channel.id, false);
        if (thread) await openThread(thread.parent.id);
    } catch {
        // the next refresh tries again
    }
}, REFRESH_MS);

loadList().then(route).then(() => status(""), error => status(error.message, true));
