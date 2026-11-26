(function (root, factory) {
    const exported = factory();
    if (typeof module === "object" && module.exports) module.exports = exported;
    else root.CmAgentV3ProjectTree = exported;
})(typeof globalThis === "object" ? globalThis : this, function () {
    "use strict";

    function create({document, selectProject, selectConversation, newConversation}) {
        const container = document.createElement("div");
        container.className = "v3-project-tree";
        const target = document.getElementById("v3ProjectSelectorNavigation");
        target.prepend(container);
        target.classList.add("v3-project-tree-active");
        document.body.classList.add("v3-project-tree-active");
        let expanded = null;

        function button(label, className, action) {
            const element = document.createElement("button");
            element.type = "button";
            element.className = className;
            element.textContent = label;
            element.addEventListener("click", action);
            return element;
        }

        const heading = document.createElement("div");
        heading.className = "v3-project-tree-heading";
        const title = document.createElement("span");
        title.textContent = "项目";
        const manage = document.createElement("a");
        manage.href = "/console/v3/projects.html";
        manage.className = "v3-project-add";
        manage.textContent = "＋";
        manage.setAttribute("aria-label", "添加或管理项目");
        heading.append(title, manage);

        const search = document.createElement("input");
        search.id = "v3ProjectConversationSearch";
        search.type = "search";
        search.placeholder = "查找已加载的项目会话";
        search.setAttribute("aria-label", search.placeholder);
        search.hidden = true;
        const groups = document.createElement("div");
        container.append(heading, search, groups);

        let displayed = [];
        let selection = {projectId: "", conversations: [], conversationId: ""};
        search.addEventListener("input", draw);

        function render(projects, selectedId, conversations = [], selectedConversationId = "") {
            displayed = projects;
            selection = {projectId: selectedId, conversations, conversationId: selectedConversationId};
            if (selectedId && expanded === null) expanded = selectedId;
            draw();
        }

        function draw() {
            groups.replaceChildren();
            const query = search.value?.trim().toLocaleLowerCase() || "";
            for (const project of displayed) {
                const selected = project.id === selection.projectId;
                const conversations = selected ? selection.conversations.filter(conversation =>
                    (conversation.title || "新会话").toLocaleLowerCase().includes(query)) : [];
                if (query && !project.name.toLocaleLowerCase().includes(query) && !conversations.length) continue;

                const group = document.createElement("section");
                group.className = "v3-project-group";
                const open = expanded === project.id;
                const projectButton = button(project.name, "v3-project-row", () => {
                    expanded = open ? "" : project.id;
                    draw();
                    if (!open) selectProject(project.id, project.source || "local");
                });
                projectButton.setAttribute("aria-expanded", String(open));
                projectButton.setAttribute("aria-label", `${project.name}（${project.source === "client" ? "配对设备" : "本机"}项目）`);
                group.append(projectButton);
                if (open) {
                    const threads = document.createElement("div");
                    threads.className = "v3-project-threads";
                    for (const conversation of conversations) {
                        const thread = button(conversation.title || "新会话", "v3-project-thread", () => selectConversation(conversation.id));
                        thread.title = thread.textContent;
                        thread.setAttribute("aria-pressed", String(conversation.id === selection.conversationId));
                        threads.append(thread);
                    }
                    if (selected && !query && project.state !== "ARCHIVED") {
                        threads.append(button("＋ 新建会话", "v3-project-thread v3-project-new", () => newConversation()));
                    }
                    group.append(threads);
                }
                groups.append(group);
            }
            if (query && !groups.firstChild) {
                const empty = document.createElement("p");
                empty.className = "v3-project-search-empty";
                empty.textContent = "已加载的项目与会话中没有匹配结果。";
                groups.append(empty);
            }
        }
        return {render, dispose() {
            container.remove();
            target.classList.remove("v3-project-tree-active");
            document.body.classList.remove("v3-project-tree-active");
        }};
    }
    return {create};
});
