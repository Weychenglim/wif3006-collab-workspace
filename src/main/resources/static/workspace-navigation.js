const modules = [
    ["auth", "/auth.html", "Workspace"],
    ["channels", "/channels.html", "Channels"],
    ["index", "/", "Kanban Board"],
    ["docs", "/docs.html", "Shared Documents"],
    ["polls", "/polls.html", "Team Polls"]
];

for (const navigation of document.querySelectorAll(".ui-module-nav[data-module]")) {
    navigation.replaceChildren(...modules.map(([id, url, label]) => {
        const link = document.createElement("a");
        link.href = url;
        link.textContent = label;
        if (id === navigation.dataset.module) link.setAttribute("aria-current", "page");
        return link;
    }));
}
