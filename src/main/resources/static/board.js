const columns = [
    ["TODO", "To Do", "toDo"],
    ["IN_PROGRESS", "In Progress", "inProgress"],
    ["DONE", "Done", "done"]
];
const byId = id => document.getElementById(id);
const board = byId("board");
const boardSelect = byId("board-select");
const boardDialog = byId("board-dialog");
const boardForm = byId("board-form");
const filter = byId("only-overdue");
const search = byId("task-search");
const assigneeFilter = byId("assignee-filter");
const clearFilters = byId("clear-filters");
const taskDialog = byId("task-dialog");
const taskForm = byId("task-form");
const limitDialog = byId("limit-dialog");
const limitForm = byId("limit-form");
const confirmDialog = byId("confirm-dialog");
const dateFormat = new Intl.DateTimeFormat("en-MY", {dateStyle: "medium", timeZone: "UTC"});
let state;
let boardList;
let renamingBoard;
let editingTask;
let editingColumn;
let saving = false;
let draggedTask;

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

function initials(name) {
    return name.trim().split(/\s+/).slice(0, 2).map(part => part[0]).join("").toUpperCase();
}

function selectControl(label, accessibleLabel, options, value, action) {
    const wrapper = element("label", label, "ui-field");
    const control = element("select");
    control.setAttribute("aria-label", accessibleLabel);
    for (const [key, name] of options) control.add(new Option(name, key));
    control.value = value;
    control.addEventListener("change", () => {
        const chosen = control.value;
        control.value = value;
        if (!saving) action(chosen);
    });
    wrapper.append(control);
    return wrapper;
}

function status(message, error = false) {
    const node = byId("status");
    node.textContent = message;
    if (error) node.dataset.tone = "danger";
    else delete node.dataset.tone;
}

async function request(path, method = "GET", body) {
    const headers = {};
    if (body !== undefined) headers["Content-Type"] = "application/json";
    if (boardList) headers["X-Kanban-Workspace"] = encodeURIComponent(boardList.workspaceId);
    const response = await fetch("/api" + path, {
        method,
        headers,
        cache: "no-store",
        body: body === undefined ? undefined : JSON.stringify(body)
    });
    const result = await response.json();
    if (!response.ok) {
        const error = new Error(result.message || "The board could not save this change.");
        error.code = result.code;
        error.status = response.status;
        throw error;
    }
    return result;
}

function stopForWorkspaceError(error) {
    const changed = error.code === "WORKSPACE_CHANGED";
    const needsWorkspace = error.status === 401 || error.code === "WORKSPACE_NOT_FOUND" ||
        (error.status === 403 && error.code !== "BOARD_READ_ONLY");
    if (!changed && !needsWorkspace) return false;
    state = undefined;
    for (const dialog of [boardDialog, taskDialog, limitDialog, confirmDialog]) {
        if (dialog.open) dialog.close();
    }
    for (const id of ["board-controls", "workspace-account", "board-context", "board-progress",
        "board-toolbar", "new-task", "archive-notice", "read-only-notice", "no-matches"]) {
        byId(id).hidden = true;
    }
    board.replaceChildren();
    byId("workspace").textContent = "";
    byId("workspace-notice").hidden = !needsWorkspace;
    byId("reload-notice").hidden = !changed;
    status(error.message, true);
    byId(changed ? "reload-notice" : "workspace-notice").querySelector("a").focus();
    return true;
}

function boardPath(id = state.boardId) {
    return "/boards/" + encodeURIComponent(id);
}

function requestBoard(path = "", method = "GET", body) {
    return request(boardPath() + path, method, body);
}

function rememberBoard(summary) {
    const position = boardList.boards.findIndex(entry => entry.id === summary.id);
    if (position < 0) {
        boardList.boards.push(summary);
    } else {
        boardList.boards[position] = summary;
    }
}

async function change(action, message, showError = error => status(error.message, true)) {
    if (saving) return;
    saving = true;
    boardSelect.disabled = true;
    try {
        state = await action();
        render();
        status(message);
    } catch (error) {
        if (stopForWorkspaceError(error)) return;
        if (["ASSIGNMENT_CHANGED", "TASK_NOT_FOUND", "BOARD_ARCHIVED", "BOARD_READ_ONLY"].includes(error.code)) {
            try {
                if (error.code === "BOARD_READ_ONLY") {
                    for (const dialog of [boardDialog, taskDialog, limitDialog]) {
                        if (dialog.open) dialog.close();
                    }
                }
                if (error.code === "BOARD_ARCHIVED") {
                    boardList = await request("/boards");
                }
                state = await requestBoard();
                render();
            } catch (refreshError) {
                if (!stopForWorkspaceError(refreshError)) status("The board could not refresh.", true);
                return;
            }
            if (error.code === "BOARD_READ_ONLY") {
                status(error.message, true);
                boardSelect.focus();
                return;
            }
        }
        showError(error);
    } finally {
        saving = false;
        boardSelect.disabled = false;
    }
}

function canEdit() {
    return state.canEdit && !state.archived;
}

function cardPath(task) {
    return "/tasks/" + encodeURIComponent(task.id);
}

function ask(title, message, actionLabel, destructive = false) {
    byId("confirm-heading").textContent = title;
    byId("confirm-message").textContent = message;
    const confirmButton = byId("confirm-button");
    confirmButton.textContent = actionLabel;
    confirmButton.classList.toggle("ui-button--destructive", destructive);
    confirmButton.classList.toggle("ui-button--primary", !destructive);
    confirmDialog.returnValue = "";
    return new Promise(resolve => {
        confirmDialog.addEventListener("close", () => resolve(confirmDialog.returnValue === "confirm"), {once: true});
        confirmDialog.showModal();
    });
}

function assign(task, memberId) {
    const path = cardPath(task) + "/assignee";
    const assignment = {
        memberId: memberId || null,
        expectedAssigneeId: task.assigneeId,
        expectedRevision: task.revision,
        confirmOverload: false
    };
    return change(async () => {
        try {
            return await requestBoard(path, "PUT", assignment);
        } catch (error) {
            if (error.code !== "WORKLOAD_WARNING") throw error;
            const confirmed = await ask("Workload warning", error.message, "Assign anyway");
            if (!confirmed) return requestBoard();
            return requestBoard(path, "PUT", {...assignment, confirmOverload: true});
        }
    }, "Board up to date.");
}

function moveTask(task, column) {
    return change(() => requestBoard(cardPath(task) + "/column", "PUT", {column}), "Task moved.");
}

function clearDrag() {
    draggedTask = undefined;
    for (const element of board.querySelectorAll(".drop-target, .dragging")) {
        element.classList.remove("drop-target", "dragging");
    }
}

function enableDrop(lane, column) {
    lane.addEventListener("dragover", event => {
        if (!draggedTask || draggedTask.column === column || saving) return;
        event.preventDefault();
        event.dataTransfer.dropEffect = "move";
        lane.classList.add("drop-target");
    });
    lane.addEventListener("dragleave", event => {
        if (!lane.contains(event.relatedTarget)) lane.classList.remove("drop-target");
    });
    lane.addEventListener("drop", event => {
        event.preventDefault();
        const task = draggedTask;
        clearDrag();
        if (task && task.column !== column && !saving) moveTask(task, column);
    });
}

function cardMenu(task, heading, card, members) {
    const controls = element("div", undefined, "card-controls");
    controls.id = "actions-" + task.id;
    controls.hidden = true;
    const menu = button("···", () => {
        const reveal = controls.hidden;
        for (const open of board.querySelectorAll('.card-summary[aria-expanded="true"]')) {
            open.setAttribute("aria-expanded", "false");
            open.closest(".card").querySelector(".card-controls").hidden = true;
        }
        controls.hidden = !reveal;
        menu.setAttribute("aria-expanded", String(reveal));
    }, "card-summary ui-icon-button ui-button--quiet");
    menu.setAttribute("aria-label", "Actions for " + task.title);
    menu.setAttribute("aria-controls", controls.id);
    menu.setAttribute("aria-expanded", "false");
    heading.append(menu);
    controls.append(
        selectControl("Move to", "Move " + task.title, columns, task.column, column => moveTask(task, column)),
        selectControl("Assignee", "Assign " + task.title, members, task.assigneeId || "",
            memberId => assign(task, memberId))
    );
    const remove = button("Delete task", async () => {
        if (saving) return;
        if (await ask("Delete task?", task.title + " will be removed from the board.", "Delete task", true)) {
            change(() => requestBoard(cardPath(task), "DELETE"), "Task deleted.");
        }
    }, "ui-button--danger ui-button--quiet ui-button--compact");
    remove.setAttribute("aria-label", "Delete " + task.title);
    const actions = element("div", undefined, "ui-toolbar card-menu-actions");
    actions.append(button("Edit task", () => openTask(task), "ui-button--quiet ui-button--compact"), remove);
    controls.append(actions);
    card.append(controls);
    card.addEventListener("keydown", event => {
        if (event.key === "Escape" && !controls.hidden) {
            controls.hidden = true;
            menu.setAttribute("aria-expanded", "false");
            menu.focus();
        }
    });
}

function taskCard(task, overdue, members) {
    const card = element("article", undefined, "ui-card card");
    card.dataset.task = task.id;
    const heading = element("div", undefined, "card-heading");
    const title = element("h3");
    if (!canEdit()) {
        title.textContent = task.title;
    } else {
        const edit = button(task.title, () => openTask(task), "ui-text-button card-title");
        edit.setAttribute("aria-label", "Edit " + task.title);
        title.append(edit);
        card.draggable = true;
        card.addEventListener("dragstart", event => {
            if (saving || event.target !== card) {
                event.preventDefault();
                return;
            }
            draggedTask = task;
            event.dataTransfer.effectAllowed = "move";
            event.dataTransfer.setData("text/plain", task.id);
            requestAnimationFrame(() => { if (draggedTask === task) card.classList.add("dragging"); });
        });
        card.addEventListener("dragend", clearDrag);
    }
    heading.append(title);
    const footer = element("div", undefined, "card-footer");
    const assignee = members.find(([id]) => id === task.assigneeId)?.[1];
    const person = element("span", undefined, "card-person");
    if (assignee) {
        const avatar = element("span", initials(assignee), "ui-avatar");
        avatar.setAttribute("aria-hidden", "true");
        person.append(avatar);
    }
    person.append(element("span", assignee || "Unassigned"));
    footer.append(person);
    if (task.dueDate) {
        const formatted = dateFormat.format(new Date(task.dueDate + "T00:00:00Z"));
        const due = element("time", (overdue ? "Overdue · " : "Due ") + formatted, "ui-badge card-date");
        due.dateTime = task.dueDate;
        if (overdue) due.dataset.tone = "danger";
        footer.append(due);
    }
    card.append(heading, footer);
    if (canEdit()) cardMenu(task, heading, card, members);
    return card;
}

function render() {
    const active = document.activeElement;
    const activeLabel = active?.getAttribute("aria-label");
    const activeTask = active?.closest(".card")?.dataset.task;
    const activeColumn = active?.closest(".column")?.dataset.column;
    const progress = state.progress;
    byId("workspace").textContent = state.workspace.name;
    byId("member").textContent = state.workspace.currentUser.displayName;
    byId("member-role").textContent = state.workspace.role;
    byId("member-initials").textContent = initials(state.workspace.currentUser.displayName);
    for (const id of ["workspace-account", "board-context", "board-progress", "board-toolbar"]) {
        byId(id).hidden = false;
    }
    byId("total").textContent = progress.totalTasks;
    byId("done").textContent = progress.done;
    byId("overdue").textContent = progress.overdue;
    byId("overdue").dataset.overdue = String(progress.overdue > 0);
    byId("percentage").textContent = progress.completionPercent + "%";
    byId("completion").value = progress.completionPercent;
    renderBoardControls();
    const members = [["", "Unassigned"], ...state.workspace.members.map(member => [member.id, member.displayName])];
    const overdue = new Set(state.overdueTaskIds);
    const selectedAssignee = assigneeFilter.value;
    const memberOptions = [["", "All assignees"], ["unassigned", "Unassigned"], ...members.slice(1)];
    assigneeFilter.replaceChildren(...memberOptions.map(([key, name]) => new Option(name, key)));
    assigneeFilter.value = selectedAssignee;
    const query = search.value.trim().toLowerCase();
    const filtering = Boolean(query || selectedAssignee || filter.checked);
    const visible = state.tasks.filter(task => (
        (!query || task.title.toLowerCase().includes(query)) &&
        (!selectedAssignee || (task.assigneeId ?? "unassigned") === selectedAssignee) &&
        (!filter.checked || overdue.has(task.id))
    ));
    clearFilters.hidden = !filtering;
    byId("filter-summary").textContent = filtering ? visible.length + " of " + progress.totalTasks + " tasks" : "";
    byId("no-matches").hidden = !filtering || visible.length !== 0;
    const symbols = ["○", "◐", "✓"];
    const lanes = columns.map(([key, name, count], index) => {
        const lane = element("section", undefined, "column");
        lane.dataset.column = key;
        lane.setAttribute("aria-label", name);
        const heading = element("div", undefined, "column-heading");
        const limit = state.columnLimits[key];
        const full = limit !== undefined && progress[count] >= limit;
        lane.classList.toggle("at-capacity", full);
        if (canEdit()) enableDrop(lane, key);
        const capacity = limit === undefined ? String(progress[count]) : progress[count] + " / " + limit;
        const title = element("div", undefined, "lane-title");
        const symbol = element("span", symbols[index], "lane-symbol");
        symbol.setAttribute("aria-hidden", "true");
        const badge = element("span", capacity + (full ? " · Full" : ""), "capacity ui-badge");
        if (full) badge.dataset.tone = "warning";
        title.append(symbol, element("h2", name));
        heading.append(title, badge);
        if (canEdit()) {
            const editLimit = button("Set limit", () => openLimit(key, name, limit), "ui-button--quiet ui-button--compact");
            editLimit.setAttribute("aria-label", "Set limit for " + name);
            heading.append(editLimit);
        }
        lane.append(heading);
        const columnTasks = visible.filter(task => task.column === key);
        if (columnTasks.length === 0 && (visible.length || !filtering)) {
            lane.append(element("p", filtering ? "No matching tasks" : "No tasks", "ui-empty"));
        }
        for (const task of columnTasks) lane.append(taskCard(task, overdue.has(task.id), members));
        return lane;
    });
    board.replaceChildren(...lanes);
    if (activeLabel && activeColumn) {
        const replacementCard = activeTask && [...board.querySelectorAll(".card")].find(card => card.dataset.task === activeTask);
        const lane = lanes.find(item => item.dataset.column === activeColumn);
        const scope = activeTask ? replacementCard : lane;
        const matchingControl = [...(scope?.querySelectorAll("[aria-label]") ?? [])]
            .find(control => control.getAttribute("aria-label") === activeLabel);
        const visibleControl = matchingControl?.closest("[hidden]") ? null : matchingControl;
        (visibleControl || replacementCard?.querySelector(".card-summary") ||
            lane?.querySelector(".column-heading button") || boardSelect).focus();
    }
}

function renderBoardControls() {
    const options = boardList.boards.map(entry => new Option(
        entry.archived ? entry.name + " (archived)" : entry.name, entry.id));
    boardSelect.replaceChildren(...options);
    boardSelect.value = state.boardId;
    byId("board-name").textContent = boardList.boards.find(entry => entry.id === state.boardId)?.name || state.workspace.name;
    byId("board-controls").hidden = false;
    byId("archive-notice").hidden = !state.archived;
    byId("read-only-notice").hidden = state.archived || state.canEdit;
    byId("new-board").hidden = !state.canEdit;
    for (const id of ["new-task", "rename-board", "archive-board"]) {
        byId(id).hidden = !canEdit();
    }
}

function resetFilters() {
    search.value = "";
    assigneeFilter.value = "";
    filter.checked = false;
}

function openBoardForm(rename) {
    if (saving) return;
    renamingBoard = rename;
    const current = boardList.boards.find(entry => entry.id === state.boardId);
    byId("board-heading").textContent = rename ? "Rename board" : "New board";
    byId("board-error").textContent = "";
    boardForm.elements.boardName.value = rename ? current.name : "";
    boardDialog.showModal();
}

async function switchBoard(id) {
    if (saving || id === state.boardId) return;
    await change(async () => {
        const [directory, selected] = await Promise.all([request("/boards"), request(boardPath(id))]);
        boardList = directory;
        resetFilters();
        return selected;
    }, "Board opened.");
    if (!state) return;
    boardSelect.value = state.boardId;
    boardSelect.focus();
}

function openTask(task) {
    if (saving) return;
    editingTask = task;
    byId("task-heading").textContent = task ? "Edit task" : "New task";
    byId("task-error").textContent = "";
    taskForm.elements.title.value = task?.title || "";
    taskForm.elements.dueDate.value = task?.dueDate || "";
    taskDialog.showModal();
}

function openLimit(key, name, limit) {
    if (saving) return;
    editingColumn = key;
    byId("limit-heading").textContent = name + " limit";
    byId("limit-error").textContent = "";
    limitForm.elements.limit.value = limit ?? "";
    limitDialog.showModal();
}

function saveForm(form, dialog, errorId, save, message) {
    if (saving) return;
    const submit = form.querySelector("[type='submit']");
    const error = byId(errorId);
    let archived = false;
    submit.disabled = true;
    error.textContent = "";
    change(async () => {
        const updated = await save();
        dialog.close();
        return updated;
    }, message, failure => {
        if (failure.code === "BOARD_ARCHIVED") {
            archived = true;
            dialog.close();
            status(failure.message, true);
        } else {
            error.textContent = failure.message;
        }
    })
        .finally(() => {
            submit.disabled = false;
            if (archived) boardSelect.focus();
        });
}

boardForm.addEventListener("submit", event => {
    event.preventDefault();
    const body = {name: boardForm.elements.boardName.value.trim()};
    saveForm(boardForm, boardDialog, "board-error", async () => {
        const summary = renamingBoard
            ? await requestBoard("", "PUT", body)
            : await request("/boards", "POST", body);
        rememberBoard(summary);
        if (!renamingBoard) resetFilters();
        return request(boardPath(summary.id));
    }, renamingBoard ? "Board renamed." : "Board created.");
});

taskForm.addEventListener("submit", event => {
    event.preventDefault();
    const body = {title: taskForm.elements.title.value.trim(), dueDate: taskForm.elements.dueDate.value || null};
    saveForm(taskForm, taskDialog, "task-error", async () => {
        if (editingTask) return requestBoard(cardPath(editingTask), "PUT", body);
        await requestBoard("/tasks", "POST", body);
        return requestBoard();
    }, editingTask ? "Task updated." : "Task created.");
});

limitForm.addEventListener("submit", event => {
    event.preventDefault();
    const value = limitForm.elements.limit.value;
    saveForm(limitForm, limitDialog, "limit-error",
        () => requestBoard("/limits/" + editingColumn, "PUT", {limit: value === "" ? null : Number(value)}),
        "Column limit updated.");
});

for (const close of document.querySelectorAll("[data-close]")) {
    close.addEventListener("click", () => close.closest("dialog").close());
}
byId("new-task").addEventListener("click", () => openTask());
byId("new-board").addEventListener("click", () => openBoardForm(false));
byId("rename-board").addEventListener("click", () => openBoardForm(true));
byId("archive-board").addEventListener("click", async () => {
    if (saving) return;
    const confirmed = await ask("Archive board?",
        "You can still view its cards and progress. Archiving turns off editing.", "Archive board", true);
    if (!confirmed) return;
    await change(async () => {
        rememberBoard(await requestBoard("/archive", "PUT"));
        return requestBoard();
    }, "Board archived.");
    boardSelect.focus();
});
boardSelect.addEventListener("change", () => switchBoard(boardSelect.value));
filter.addEventListener("change", () => { if (state) render(); });
search.addEventListener("input", () => { if (state) render(); });
assigneeFilter.addEventListener("change", () => { if (state) render(); });
clearFilters.addEventListener("click", () => {
    resetFilters();
    render();
    search.focus();
});

try {
    boardList = await request("/boards");
    state = await request(boardPath(boardList.defaultBoardId));
    render();
    status("");
} catch (error) {
    if (!stopForWorkspaceError(error)) status("The board could not load. Refresh the page to try again.", true);
}

window.addEventListener("pageshow", event => {
    if (event.persisted) location.reload();
});
