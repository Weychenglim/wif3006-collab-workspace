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

function selectControl(label, accessibleLabel, options, value, action) {
    const wrapper = element("label", label);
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
    byId("status").textContent = message;
    byId("status").classList.toggle("error", error);
}

async function request(path, method = "GET", body) {
    const response = await fetch("/api" + path, {
        method,
        headers: body === undefined ? {} : {"Content-Type": "application/json"},
        body: body === undefined ? undefined : JSON.stringify(body)
    });
    const result = await response.json();
    if (!response.ok) {
        const error = new Error(result.message || "The board could not save this change.");
        error.code = result.code;
        throw error;
    }
    return result;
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
        if (["ASSIGNMENT_CHANGED", "TASK_NOT_FOUND", "BOARD_ARCHIVED"].includes(error.code)) {
            try {
                if (error.code === "BOARD_ARCHIVED") {
                    boardList = await request("/boards");
                }
                state = await requestBoard();
                render();
            } catch {
                status("The board could not refresh.", true);
                return;
            }
        }
        showError(error);
    } finally {
        saving = false;
        boardSelect.disabled = false;
    }
}

function cardPath(task) {
    return "/tasks/" + encodeURIComponent(task.id);
}

function ask(title, message, actionLabel) {
    byId("confirm-heading").textContent = title;
    byId("confirm-message").textContent = message;
    byId("confirm-button").textContent = actionLabel;
    confirmDialog.returnValue = "";
    return new Promise(resolve => {
        confirmDialog.addEventListener("close", () => resolve(confirmDialog.returnValue === "confirm"), {once: true});
        confirmDialog.showModal();
    });
}

function assign(task, memberId) {
    const path = cardPath(task) + "/assignee";
    const assignment = {memberId: memberId || null, expectedAssigneeId: task.assigneeId, confirmOverload: false};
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

function taskCard(task, overdue, members) {
    const card = element("article", undefined, "card");
    const heading = element("div", undefined, "card-heading");
    heading.append(element("h3", task.title));
    let date = "No due date";
    if (task.dueDate) {
        const formatted = dateFormat.format(new Date(task.dueDate + "T00:00:00Z"));
        date = (overdue ? "Overdue · " : "Due ") + formatted;
    }
    card.append(heading, element("p", date, overdue ? "due overdue" : "due"));
    if (state.archived) {
        const assignee = members.find(([id]) => id === task.assigneeId)?.[1] || "Unassigned";
        card.append(element("p", assignee, "archived-assignee"));
        return card;
    }
    const edit = button("Edit", () => openTask(task));
    edit.setAttribute("aria-label", "Edit " + task.title);
    heading.append(edit);
    const controls = element("div", undefined, "card-controls");
    controls.append(
        selectControl("Move to", "Move " + task.title, columns, task.column,
            column => change(() => requestBoard(cardPath(task) + "/column", "PUT", {column}), "Task moved.")),
        selectControl("Assignee", "Assign " + task.title, members, task.assigneeId || "",
            memberId => assign(task, memberId))
    );
    const remove = button("Delete", async () => {
        if (saving) return;
        if (await ask("Delete task?", task.title + " will be removed from the board.", "Delete task")) {
            change(() => requestBoard(cardPath(task), "DELETE"), "Task deleted.");
        }
    }, "delete");
    remove.setAttribute("aria-label", "Delete " + task.title);
    card.append(controls, remove);
    return card;
}

function render() {
    const activeLabel = document.activeElement?.getAttribute("aria-label");
    const progress = state.progress;
    byId("workspace").textContent = state.workspace.name;
    byId("member").textContent = state.workspace.currentUser.displayName;
    byId("total").textContent = progress.totalTasks;
    byId("done").textContent = progress.done;
    byId("overdue").textContent = progress.overdue;
    byId("percentage").textContent = progress.completionPercent + "%";
    byId("completion").value = progress.completionPercent;
    renderBoardControls();
    const members = [["", "Unassigned"], ...state.workspace.members.map(member => [member.id, member.displayName])];
    const overdue = new Set(state.overdueTaskIds);
    const lanes = columns.map(([key, name, count]) => {
        const lane = element("section", undefined, "column");
        lane.dataset.column = key;
        lane.setAttribute("aria-label", name);
        const heading = element("div", undefined, "column-heading");
        const limit = state.columnLimits[key];
        const full = limit !== undefined && progress[count] >= limit;
        const capacity = limit === undefined ? String(progress[count]) : progress[count] + " / " + limit;
        heading.append(element("h2", name), element("span", capacity + (full ? " · Full" : ""),
            full ? "capacity full" : "capacity"));
        if (!state.archived) {
            const editLimit = button("Set limit", () => openLimit(key, name, limit));
            editLimit.setAttribute("aria-label", "Set " + name + " limit");
            heading.append(editLimit);
        }
        lane.append(heading);
        const visible = state.tasks.filter(task => task.column === key && (!filter.checked || overdue.has(task.id)));
        if (visible.length === 0) {
            lane.append(element("p", filter.checked ? "No overdue tasks" : "No tasks", "empty"));
        }
        for (const task of visible) lane.append(taskCard(task, overdue.has(task.id), members));
        return lane;
    });
    board.replaceChildren(...lanes);
    if (activeLabel) {
        const matchingControl = [...board.querySelectorAll("[aria-label]")].find(
            control => control.getAttribute("aria-label") === activeLabel);
        matchingControl?.focus();
    }
}

function renderBoardControls() {
    const options = boardList.boards.map(entry => new Option(
        entry.archived ? entry.name + " (archived)" : entry.name, entry.id));
    boardSelect.replaceChildren(...options);
    boardSelect.value = state.boardId;
    byId("board-controls").hidden = false;
    byId("archive-notice").hidden = !state.archived;
    byId("new-task").disabled = false;
    for (const id of ["new-task", "rename-board", "archive-board"]) {
        byId(id).hidden = state.archived;
    }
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
        filter.checked = false;
        return selected;
    }, "Board opened.");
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
    submit.disabled = true;
    error.textContent = "";
    change(async () => {
        const updated = await save();
        dialog.close();
        return updated;
    }, message, failure => {
        if (failure.code === "BOARD_ARCHIVED") {
            dialog.close();
            boardSelect.focus();
            status(failure.message, true);
        } else {
            error.textContent = failure.message;
        }
    })
        .finally(() => { submit.disabled = false; });
}

boardForm.addEventListener("submit", event => {
    event.preventDefault();
    const body = {name: boardForm.elements.boardName.value.trim()};
    saveForm(boardForm, boardDialog, "board-error", async () => {
        const summary = renamingBoard
            ? await requestBoard("", "PUT", body)
            : await request("/boards", "POST", body);
        rememberBoard(summary);
        if (!renamingBoard) filter.checked = false;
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
        "You can still view its cards and progress. Archiving turns off editing.", "Archive board");
    if (!confirmed) return;
    await change(async () => {
        rememberBoard(await requestBoard("/archive", "PUT"));
        return requestBoard();
    }, "Board archived.");
    boardSelect.focus();
});
boardSelect.addEventListener("change", () => switchBoard(boardSelect.value));
filter.addEventListener("change", () => { if (state) render(); });

try {
    boardList = await request("/boards");
    state = await request(boardPath(boardList.defaultBoardId));
    render();
    status("");
} catch {
    status("The board could not load. Refresh the page to try again.", true);
}
