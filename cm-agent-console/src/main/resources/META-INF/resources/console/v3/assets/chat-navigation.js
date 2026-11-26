(function (root, factory) {
    const api = factory();
    if (typeof module === "object" && module.exports) module.exports = api;
    else root.CmAgentV3ConversationNavigation = api;
})(typeof globalThis === "object" ? globalThis : this, function () {
    "use strict";
    const LIMIT = 30;
    const sourcePaths = {local: "/api/projects", client: "/api/client-projects"};
    const projectKey = project => project ? project.source + ":" + project.id : "";
    const sameProject = (left, right) => projectKey(left) === projectKey(right);
    const headersFor = project => project?.source === "client" ? {"X-CM-Agent-Client-Project": "1"}
        : project?.source === "local" ? {"X-CM-Agent-Local-Project": "1"} : {};
    const conversationBase = id => "/api/conversations/" + encodeURIComponent(id);
    const symbols = {
        plus: "M12 5v14M5 12h14",
        folder: "M3 7V5h7l2 3h9v12H3Z",
        thread: "M20 11.5a8 8 0 0 1-8 8 8.4 8.4 0 0 1-3.2-.7L4 21l1.6-4.8a8 8 0 1 1 14.4-4.7Z",
        edit: "M16.5 3.5a2.1 2.1 0 0 1 3 3L8 18l-4 1 1-4Z",
        trash: "M3 6h18M8 6V4h8v2M6 6l1 14h10l1-14"
    };
    // 静态对话框放在侧栏之外。移动端侧栏关闭时会 inert，搜索快捷键仍需能打开对话框。
    const dialogs = `
        <dialog id="v3ConversationSearchDialog" class="v3-conversation-search" aria-labelledby="v3ConversationSearchTitle">
            <header>
                <h2 id="v3ConversationSearchTitle">搜索项目与会话</h2>
                <button id="v3ConversationSearchClose" class="v3-icon-button" type="button" aria-label="关闭搜索">
                    <svg viewBox="0 0 24 24" aria-hidden="true"><path d="m6 6 12 12M18 6 6 18"/></svg>
                </button>
            </header>
            <input id="chatConversationSearch" type="search" placeholder="输入关键词搜索项目、会话标题或消息正文..." aria-labelledby="v3ConversationSearchTitle" autocomplete="off" spellcheck="false">
            <div id="v3ConversationSearchResults" class="v3-conversation-search-results"></div>
            <footer><span id="v3ConversationSearchFooterHint">支持搜索全部会话标题与消息正文</span><span><kbd>Esc</kbd> 关闭</span></footer>
        </dialog>
        <dialog id="v3ConversationRenameDialog" class="v3-project-registration" aria-labelledby="v3ConversationRenameTitle">
            <form id="v3ConversationRenameForm">
                <header class="v3-project-registration-heading">
                    <h2 id="v3ConversationRenameTitle">重命名会话</h2>
                    <button id="v3ConversationRenameDismiss" class="v3-icon-button" type="button" aria-label="关闭重命名对话框">
                        <svg viewBox="0 0 24 24" aria-hidden="true"><path d="m6 6 12 12M18 6 6 18"/></svg>
                    </button>
                </header>
                <p class="v3-project-registration-help">设置清晰标题便于后续在侧栏或搜索中快速定位。</p>
                <div class="v3-project-registration-field">
                    <label for="v3ConversationRenameInput">会话标题</label>
                    <input id="v3ConversationRenameInput" type="text" maxlength="120" autocomplete="off" required>
                </div>
                <p id="v3ConversationRenameStatus" class="v3-project-registration-status" role="status" aria-live="polite"></p>
                <footer class="v3-project-registration-actions">
                    <button id="v3ConversationRenameCancel" class="button ghost" type="button">取消</button>
                    <button id="v3ConversationRenameSave" class="button primary" type="submit">保存标题</button>
                </footer>
            </form>
        </dialog>
        <dialog id="v3ConversationDeleteDialog" class="v3-project-registration" aria-labelledby="v3ConversationDeleteTitle">
            <form id="v3ConversationDeleteForm">
                <header class="v3-project-registration-heading">
                    <h2 id="v3ConversationDeleteTitle">删除会话</h2>
                    <button id="v3ConversationDeleteDismiss" class="v3-icon-button" type="button" aria-label="关闭删除对话框">
                        <svg viewBox="0 0 24 24" aria-hidden="true"><path d="m6 6 12 12M18 6 6 18"/></svg>
                    </button>
                </header>
                <p id="v3ConversationDeletePrompt" class="v3-project-registration-help">删除后该会话将不再显示在侧栏与搜索中，历史运行审计记录仍受平台合规保留。</p>
                <p id="v3ConversationDeleteStatus" class="v3-project-registration-status" role="status" aria-live="polite"></p>
                <footer class="v3-project-registration-actions">
                    <button id="v3ConversationDeleteCancel" class="button ghost" type="button">取消</button>
                    <button id="v3ConversationDeleteConfirm" class="button danger" type="submit">确认删除</button>
                </footer>
            </form>
        </dialog>
        <dialog id="v3ProjectRegistration" class="v3-project-registration" aria-labelledby="v3ProjectRegistrationTitle"
                aria-describedby="v3ProjectRegistrationHelp">
            <form id="v3ProjectRegistrationForm">
                <header class="v3-project-registration-heading">
                    <h2 id="v3ProjectRegistrationTitle">新建项目</h2>
                    <button id="v3ProjectRegistrationDismiss" class="v3-icon-button" type="button" aria-label="关闭新建项目">
                        <svg viewBox="0 0 24 24" aria-hidden="true"><path d="m6 6 12 12M18 6 6 18"/></svg>
                    </button>
                </header>
                <p id="v3ProjectRegistrationHelp" class="v3-project-registration-help">先选择服务端本机文件夹，再填写项目名称。</p>
                <div class="v3-project-registration-field">
                    <label for="v3ProjectRegistrationName">项目名称</label>
                    <input id="v3ProjectRegistrationName" type="text" placeholder="例如：我的项目" maxlength="120" autocomplete="off" required disabled>
                </div>
                <div class="v3-project-registration-field">
                    <span id="v3ProjectDirectoryLabel">项目目录</span>
                    <div class="v3-project-directory-actions" role="group" aria-labelledby="v3ProjectDirectoryLabel">
                        <button id="v3ProjectPickDirectory" class="button ghost" type="button" autofocus>
                            <svg viewBox="0 0 24 24" aria-hidden="true"><path d="M3 7V5h7l2 3h9v12H3Z"/></svg>
                            选择服务端文件夹
                        </button>
                        <button id="v3ProjectCheckDirectory" class="button ghost" type="button" hidden>核对选择状态</button>
                    </div>
                    <p id="v3ProjectRegistrationStatus" class="v3-project-registration-status" role="status">尚未选择文件夹。</p>
                </div>
                <footer class="v3-project-registration-actions">
                    <button id="v3ProjectRegistrationClose" class="button ghost" type="button">取消</button>
                    <button id="v3ProjectRegistrationSave" class="button primary" type="submit" disabled>新建项目</button>
                </footer>
            </form>
        </dialog>`;

    function rootEntries(threads, projects, query = "") {
        const search = query.trim().toLocaleLowerCase();
        return [...threads.map(thread => ({thread, date: thread.updatedAt, id: thread.id})),
            ...projects.map(project => ({project, date: project.updatedAt, id: projectKey(project)}))]
            .filter(row => !search || String(row.project?.name ?? row.thread?.title ?? "").toLocaleLowerCase().includes(search)
                || row.project?.matchedChild)
            .sort((a, b) => (Date.parse(b.date) || 0) - (Date.parse(a.date) || 0) || String(b.id).localeCompare(String(a.id)));
    }

    function requestPayload(input, localClient, project, mode) {
        if (project?.source === "client" && localClient) throw new Error("设备项目使用已绑定的执行设备。");
        return {input, localClient, useSelectedAgent: true,
            ...(project && !localClient ? {projectAuthorizationMode: project.source === "client" ? "ASK_ON_EFFECT" : mode} : {})};
    }

    function threadAge(date, now = new Date()) {
        const instant = new Date(date);
        if (!date || !Number.isFinite(instant.getTime())) return "";
        const minutes = Math.max(0, Math.floor((now - instant) / 60_000));
        if (minutes < 1) return "刚刚";
        const day = value => Date.UTC(value.getFullYear(), value.getMonth(), value.getDate()) / 86_400_000;
        const days = day(now) - day(instant);
        if (days === 1) return "昨天";
        if (days === 2) return "前天";
        if (days > 2) return new Intl.DateTimeFormat("zh-CN", {month: "short", day: "numeric"}).format(instant);
        return minutes < 60 ? `${minutes}分钟前` : `${Math.floor(minutes / 60)}小时前`;
    }

    function create({document, host, api, isCurrent, onSelect, onDraft, onRename, onDelete, onError, localProjects, storageKey}) {
        const $ = id => document.getElementById(id);
        const list = $("chatConversationList");
        const projectList = $("v3SidebarProjects");
        const dialogHost = $("v3SidebarDialogs");
        dialogHost.innerHTML = dialogs;
        const search = $("v3ConversationSearchDialog");
        const searchInput = $("chatConversationSearch");
        const searchResults = $("v3ConversationSearchResults");
        const renameDialog = $("v3ConversationRenameDialog");
        const renameInput = $("v3ConversationRenameInput");
        const renameStatus = $("v3ConversationRenameStatus");
        const deleteDialog = $("v3ConversationDeleteDialog");
        const deletePrompt = $("v3ConversationDeletePrompt");
        const deleteStatus = $("v3ConversationDeleteStatus");
        const idOf = value => value.id || value.projectId;
        const label = (tag, text, className) => {
            const node = document.createElement(tag);
            node.textContent = text;
            if (className) node.className = className;
            return node;
        };
        const icon = name => {
            const namespace = "http://www.w3.org/2000/svg";
            const svg = document.createElementNS(namespace, "svg");
            svg.setAttribute("viewBox", "0 0 24 24");
            svg.setAttribute("aria-hidden", "true");
            const path = document.createElementNS(namespace, "path");
            path.setAttribute("d", symbols[name]);
            svg.append(path);
            return svg;
        };
        const button = (text, className, click) => {
            const node = document.createElement("button");
            node.type = "button";
            node.className = className;
            node.textContent = text;
            node.addEventListener("click", () => Promise.resolve().then(click).catch(onError));
            return node;
        };
        let stopped = false, scope = null, conversationId = "", cursor = "", independent = [];
        let loading = false, mounted = false, registrationTimer = null, capabilities = {};
        let searchTimer = null, searchSequence = 0, serverSearchTerm = "", serverSearchHits = [], serverSearching = false;
        let pendingRenameThread = null, pendingDeleteThread = null;
        const projects = new Map(), branches = new Map(), expanded = new Set(), menus = [];
        const valid = () => !stopped && isCurrent();
        const request = (path, project, options = {}) =>
            api.request(path, {...options, headers: {...options.headers, ...headersFor(project)}});
        const merge = (existing, incoming) => [...new Map([...existing, ...incoming].map(row => [row.id, row])).values()];
        const asArray = page => Array.isArray(page) ? page : Array.isArray(page?.items) ? page.items : [];
        const toPage = (rows, limit) => rows.length === limit ? rows.at(-1) : null;
        const oldPageQuery = (page, archive = false) => {
            const params = new URLSearchParams({limit: LIMIT});
            if (archive) params.set("includeArchived", "true");
            if (page) {
                params.set("beforeUpdatedAt", page.updatedAt);
                params.set("beforeId", page.id);
            }
            return params;
        };

        async function loadIndependent(append = false) {
            if (loading || !valid()) return;
            loading = true;
            try {
                const link = "/api/conversations?limit=" + LIMIT + (append && cursor ? "&cursor=" + encodeURIComponent(cursor) : "");
                const result = await request(link, null);
                if (!valid()) return;
                independent = append ? merge(independent, asArray(result)) : asArray(result);
                cursor = result?.nextCursor || "";
            } finally {
                loading = false;
                if (valid()) render();
            }
        }

        async function loadProjects(source, append = false) {
            const page = projects.get(source) || {rows: [], cursor: null};
            if (page.busy || !valid()) return;
            projects.set(source, page);
            page.busy = true;
            try {
                const answer = await request(sourcePaths[source] + "?" + oldPageQuery(append ? page.cursor : null, true), {source});
                if (!valid()) return;
                const rows = asArray(answer).filter(row => idOf(row)).map(row => ({...row, id: idOf(row), source}));
                page.rows = append ? merge(page.rows, rows) : rows;
                page.cursor = toPage(rows, LIMIT);
            } finally {
                page.busy = false;
                if (valid()) render();
            }
        }

        async function loadBranch(project, append = false) {
            const key = projectKey(project);
            const branch = branches.get(key) || {rows: [], cursor: null};
            if (branch.busy || !valid()) return;
            branches.set(key, branch);
            branch.busy = true;
            try {
                const path = sourcePaths[project.source] + "/" + encodeURIComponent(project.id) + "/chat/conversations";
                const reply = await request(path + "?" + oldPageQuery(append ? branch.cursor : null), project);
                if (!valid()) return;
                const rows = asArray(reply);
                branch.rows = append ? merge(branch.rows, rows) : rows;
                branch.cursor = toPage(rows, LIMIT);
                branch.loaded = true;
            } finally {
                branch.busy = false;
                if (valid()) render();
            }
        }

        function openRenameDialog(thread) {
            if (!valid() || !thread?.id || !renameDialog) return;
            pendingRenameThread = thread;
            renameInput.value = thread.title || "新会话";
            renameStatus.textContent = "";
            renameDialog.showModal();
            renameInput.focus();
            renameInput.select();
        }

        function openDeleteDialog(thread) {
            if (!valid() || !thread?.id || !deleteDialog) return;
            pendingDeleteThread = thread;
            deletePrompt.textContent = `确定删除会话“${thread.title || "新会话"}”吗？删除后将不再在侧栏与搜索中展示，已有运行审计仍受保留。`;
            deleteStatus.textContent = "";
            deleteDialog.showModal();
            $("v3ConversationDeleteConfirm")?.focus();
        }

        function threadButton(thread, project) {
            const title = thread.title || "新会话";
            const row = button("", "v3-project-thread" + (project ? " v3-nested-thread" : ""),
                () => onSelect(thread.id, project));
            row.dataset.sidebarKey = "thread:" + thread.id;
            row.append(label("span", title, "v3-nav-label"));
            const age = threadAge(thread.updatedAt);
            if (age) {
                const time = label("time", age, "v3-thread-age");
                time.dateTime = thread.updatedAt;
                row.append(time);
            }
            if (conversationId === thread.id && sameProject(scope, project)) {
                row.classList.add("active");
                row.setAttribute("aria-current", "true");
            }
            row.title = title;
            if (project) return row;
            const shell = document.createElement("div");
            shell.className = "v3-thread-item-shell" + (row.classList.contains("active") ? " active" : "");
            const actions = document.createElement("div");
            actions.className = "v3-thread-item-actions";
            const renameBtn = button("", "v3-icon-button v3-thread-action", () => openRenameDialog(thread));
            renameBtn.setAttribute("aria-label", `重命名会话 ${title}`);
            renameBtn.title = "重命名";
            renameBtn.append(icon("edit"));
            const deleteBtn = button("", "v3-icon-button v3-thread-action v3-thread-action-danger", () => openDeleteDialog(thread));
            deleteBtn.setAttribute("aria-label", `删除会话 ${title}`);
            deleteBtn.title = "删除";
            deleteBtn.append(icon("trash"));
            actions.append(renameBtn, deleteBtn);
            shell.append(row, actions);
            return shell;
        }

        function projectRow(project) {
            const group = document.createElement("div");
            group.className = "v3-unified-project";
            const key = projectKey(project), open = expanded.has(key);
            const branch = branches.get(key);
            const name = project.name || project.displayName || "项目";
            const row = button("", "v3-project-row", async () => {
                if (expanded.has(key)) expanded.delete(key);
                else expanded.add(key);
                render();
                if (expanded.has(key) && !branches.get(key)?.loaded) await loadBranch(project);
            });
            row.dataset.sidebarKey = key;
            row.setAttribute("aria-expanded", String(open));
            row.title = name;
            row.append(label("span", name + (project.state === "ARCHIVED" ? " · 已归档" : ""), "v3-nav-label"));
            group.append(row);
            if (open) {
                const nested = document.createElement("div");
                nested.className = "v3-project-threads";
                for (const thread of branch?.rows || []) nested.append(threadButton(thread, project));
                if (branch?.busy && !branch.loaded) nested.append(label("p", "正在加载会话…", "v3-sidebar-empty"));
                if (branch?.cursor) nested.append(button("加载更多会话", "v3-project-thread", () => loadBranch(project, true)));
                if (project.source === "local" && project.state !== "ARCHIVED" && capabilities.local?.conversations === true) {
                    const add = button("", "v3-project-thread v3-thread-add", () => onDraft(project));
                    add.setAttribute("aria-label", "在 " + name + " 中新建会话");
                    add.append(icon("plus"), label("span", "新建会话", "v3-nav-label"));
                    nested.append(add);
                }
                group.append(nested);
            }
            return group;
        }

        function render() {
            if (!valid()) return;
            const focusKey = document.activeElement?.dataset.sidebarKey;
            const entries = rootEntries(independent, [...projects.values()].flatMap(page => page.rows));
            projectList.replaceChildren(...entries.filter(row => row.project).map(row => projectRow(row.project)));
            list.replaceChildren(...entries.filter(row => row.thread).map(row => threadButton(row.thread, null)));
            if (!projectList.childElementCount)
                projectList.append(label("p", mounted ? "暂无可见项目。" : "正在加载项目…", "v3-sidebar-empty"));
            if (loading && !list.childElementCount) list.append(label("p", "正在加载会话…", "v3-sidebar-empty"));
            if (cursor) list.append(button("加载更多会话", "v3-project-thread", () => loadIndependent(true)));
            for (const [source, page] of projects) {
                if (page.cursor) projectList.append(button(source === "client" ? "加载更多设备项目" : "加载更多本地项目",
                    "v3-project-thread", () => loadProjects(source, true)));
            }
            if (focusKey) [...document.querySelectorAll("#v3UnifiedConversationNavigation [data-sidebar-key]")]
                .find(node => node.dataset.sidebarKey === focusKey)?.focus({preventScroll: true});
            if (search.open) renderSearch();
        }

        function scheduleServerSearch() {
            host.clearTimeout(searchTimer);
            const raw = searchInput.value.trim();
            if (!raw) {
                searchSequence += 1;
                serverSearchTerm = "";
                serverSearchHits = [];
                serverSearching = false;
                renderSearch();
                return;
            }
            renderSearch();
            const seq = ++searchSequence;
            serverSearching = true;
            renderSearch();
            searchTimer = host.setTimeout(async () => {
                try {
                    const result = await request(
                        "/api/conversations?limit=" + LIMIT + "&q=" + encodeURIComponent(raw), null);
                    if (!valid() || seq !== searchSequence) return;
                    serverSearchTerm = raw.toLocaleLowerCase();
                    serverSearchHits = asArray(result);
                    serverSearching = false;
                    if (search.open) renderSearch();
                } catch {
                    if (!valid() || seq !== searchSequence) return;
                    serverSearching = false;
                    if (search.open) renderSearch();
                }
            }, 220);
        }

        function renderSearch() {
            const term = searchInput.value.trim().toLocaleLowerCase();
            const roots = [...projects.values()].flatMap(page => page.rows);
            const matches = value => String(value || "").toLocaleLowerCase().includes(term);
            const standaloneMap = new Map();
            for (const thread of independent) {
                if (!term || matches(thread.title)) {
                    standaloneMap.set(thread.id, {thread, project: null, viaContent: false});
                }
            }
            if (term && serverSearchTerm === term) {
                for (const thread of serverSearchHits) {
                    if (!standaloneMap.has(thread.id)) {
                        standaloneMap.set(thread.id, {thread, project: null, viaContent: !matches(thread.title)});
                    }
                }
            }
            const results = [
                ...standaloneMap.values(),
                ...roots.flatMap(project => (branches.get(projectKey(project))?.rows || [])
                    .filter(thread => !term || matches(thread.title) || matches(project.name || project.displayName))
                    .map(thread => ({thread, project, viaContent: false})))
            ];
            results.sort((a, b) => (Date.parse(b.thread.updatedAt) || 0) - (Date.parse(a.thread.updatedAt) || 0));
            const row = (name, detail, kind, select) => {
                const item = button("", "v3-search-result", async () => {
                    search.close();
                    await select();
                });
                item.append(icon(kind), label("span", name, "v3-nav-label"), label("small", detail, "v3-search-detail"));
                return item;
            };
            const groups = term ? roots.filter(project => matches(project.name || project.displayName)).map(project =>
                row(project.name || project.displayName, "项目", "folder", async () => {
                    expanded.add(projectKey(project));
                    host.CmAgentV3?.openNavigation();
                    render();
                    if (!branches.get(projectKey(project))?.loaded) await loadBranch(project);
                })) : [];
            const threads = results.map(({thread, project, viaContent}) => row(thread.title || "新会话",
                project?.name || project?.displayName || (viaContent ? "普通会话 · 命中正文" : "普通会话"),
                "thread", () => onSelect(thread.id, project)));
            searchResults.replaceChildren(...groups, ...threads);
            if (!searchResults.childElementCount) {
                const emptyText = serverSearching && term
                    ? "正在检索服务端会话标题与消息正文…"
                    : (term ? "没有匹配的项目或会话。" : "暂无已加载的会话。");
                searchResults.append(label("p", emptyText, "v3-sidebar-empty"));
            }
        }

        function openSearch() {
            if (!valid() || search.open) return;
            host.clearTimeout(searchTimer);
            searchSequence += 1;
            serverSearchTerm = "";
            serverSearchHits = [];
            serverSearching = false;
            searchInput.value = "";
            renderSearch();
            search.showModal();
            searchInput.focus();
        }

        function rememberAgent(agentId) {
            if (!conversationId) return;
            try {
                host.sessionStorage?.setItem(storageKey, JSON.stringify({id: conversationId, agentId,
                    project: scope && {source: scope.source, id: scope.id}}));
            } catch { /* 浏览器禁用存储时仍可正常选择会话。 */ }
        }

        function setCurrent(id, project, agentId) {
            conversationId = id || "";
            scope = project;
            if (project) expanded.add(projectKey(project));
            try {
                if (id) rememberAgent(agentId);
                else host.sessionStorage?.removeItem(storageKey);
            } catch { /* 浏览器禁用存储时仍可正常选择会话。 */ }
            render();
            if (project && !branches.get(projectKey(project))?.loaded) void loadBranch(project).catch(onError);
        }

        async function restore(openConversation) {
            let saved;
            try { saved = JSON.parse(host.sessionStorage?.getItem(storageKey) || "null"); } catch { return; }
            if (!saved?.id || !valid()) return;
            let project = null;
            if (saved.project) {
                const {source, id} = saved.project;
                if (!Object.hasOwn(sourcePaths, source) || !id) return;
                const rows = projects.get(source)?.rows || [];
                project = rows.find(row => row.id === id) || {...await request(sourcePaths[source] + "/" + encodeURIComponent(id), {source}), id, source};
                if (!valid()) return;
                if (!projects.has(source)) projects.set(source, {rows: [], cursor: null});
                if (!rows.some(row => row.id === id)) projects.get(source).rows.push(project);
                expanded.add(projectKey(project));
                await loadBranch(project);
            }
            if (!valid()) return;
            if (openConversation) await onSelect(saved.id, project, saved.agentId);
            else setCurrent(saved.id, project, saved.agentId);
        }

        function addListener(node, type, listener) {
            node.addEventListener(type, listener);
            menus.push(() => node.removeEventListener(type, listener));
        }

        function bindWorkspaceActions() {
            const start = () => Promise.resolve().then(() => onDraft(null)).catch(onError);
            for (const id of ["v3NewConversation", "v3PlainDraft"]) {
                addListener($(id), "click", event => {
                    if (event.ctrlKey || event.metaKey || event.shiftKey || event.altKey || event.button !== 0) return;
                    event.preventDefault();
                    start();
                });
            }
            addListener($("v3FindConversation"), "click", event => {
                event.preventDefault();
                openSearch();
            });
            addListener($("v3ConversationSearchClose"), "click", () => search.close());
            addListener(searchInput, "input", scheduleServerSearch);
            for (const id of ["v3ConversationRenameDismiss", "v3ConversationRenameCancel"]) {
                addListener($(id), "click", () => renameDialog.close());
            }
            addListener($("v3ConversationRenameForm"), "submit", async event => {
                event.preventDefault();
                if (!pendingRenameThread) return;
                const nextTitle = renameInput.value.trim();
                if (!nextTitle) {
                    renameStatus.textContent = "请输入会话标题。";
                    return;
                }
                const saveBtn = $("v3ConversationRenameSave");
                saveBtn.disabled = true;
                renameStatus.textContent = "正在保存标题…";
                try {
                    const updated = await request(conversationBase(pendingRenameThread.id), null, {
                        method: "PATCH",
                        body: JSON.stringify({title: nextTitle})
                    });
                    if (!valid()) return;
                    independent = independent.map(item => item.id === updated.id ? updated : item);
                    renameDialog.close();
                    pendingRenameThread = null;
                    render();
                    await Promise.resolve(onRename?.(updated));
                } catch (error) {
                    if (valid()) renameStatus.textContent = error.message;
                } finally {
                    if (valid()) saveBtn.disabled = false;
                }
            });
            for (const id of ["v3ConversationDeleteDismiss", "v3ConversationDeleteCancel"]) {
                addListener($(id), "click", () => deleteDialog.close());
            }
            addListener($("v3ConversationDeleteForm"), "submit", async event => {
                event.preventDefault();
                if (!pendingDeleteThread) return;
                const targetId = pendingDeleteThread.id;
                const confirmBtn = $("v3ConversationDeleteConfirm");
                confirmBtn.disabled = true;
                deleteStatus.textContent = "正在删除会话…";
                try {
                    await request(conversationBase(targetId), null, {method: "DELETE"});
                    if (!valid()) return;
                    independent = independent.filter(item => item.id !== targetId);
                    if (conversationId === targetId && !scope) {
                        conversationId = "";
                        try { host.sessionStorage?.removeItem(storageKey); } catch { /* ignore */ }
                    }
                    deleteDialog.close();
                    pendingDeleteThread = null;
                    render();
                    await Promise.resolve(onDelete?.(targetId));
                } catch (error) {
                    if (valid()) deleteStatus.textContent = error.message;
                } finally {
                    if (valid()) confirmBtn.disabled = false;
                }
            });
            addListener(search, "keydown", event => {
                // 搜索框原生会先清空文本；侧栏约定 Escape 直接关闭搜索。
                if (event.key === "Escape" && !event.isComposing) {
                    event.preventDefault();
                    search.close();
                }
            });
            addListener(document, "keydown", event => {
                if (!valid() || event.defaultPrevented || event.repeat || event.isComposing
                        || (!event.ctrlKey && !event.metaKey) || event.altKey || event.shiftKey || document.querySelector("dialog[open]")) return;
                const key = event.key.toLowerCase();
                if (key === "j" || key === "k") {
                    event.preventDefault();
                    if (key === "j") start();
                    else openSearch();
                }
            });
        }

        const registration = localProjects?.createSelection({
            request: (path, options) => request(path, {source: "local"}, options),
            randomId: () => localProjects.createRequestId(host.crypto),
            changed(value) {
                if (!valid()) return;
                host.clearTimeout(registrationTimer);
                const selected = value.phase === "SELECTED";
                const unresolved = ["SELECTING", "SELECTED", "UNKNOWN", "CREATING", "CREATE_UNKNOWN"].includes(value.phase);
                $("v3ProjectRegistrationName").disabled = !selected;
                $("v3ProjectRegistrationSave").disabled = !selected;
                $("v3ProjectPickDirectory").disabled = unresolved;
                $("v3ProjectCheckDirectory").hidden = !["SELECTING", "UNKNOWN"].includes(value.phase);
                const status = $("v3ProjectRegistrationStatus");
                status.dataset.phase = value.phase;
                status.textContent = value.message || ({
                    SELECTING: "请在服务端的系统窗口选择文件夹。",
                    SELECTED: "文件夹已就绪。", CANCELLED: "目录选择已取消。",
                    UNKNOWN: "目录选择未确认，请核对状态。", EXPIRED: "目录授权已过期。",
                    FAILED: "目录选择失败。", CREATING: "正在登记项目。",
                    CREATE_UNKNOWN: "登记结果未确认，请核对项目列表。"
                })[value.phase] || "";
                if (value.phase === "SELECTING" && $("v3ProjectRegistration").open)
                    registrationTimer = host.setTimeout(() => registration.check(), 1_000);
            }
        });
        function bindRegistration() {
            if (!registration || !capabilities.local?.canRegister) return;
            $("v3NewLocalProject").hidden = false;
            addListener($("v3NewLocalProject"), "click", () => $("v3ProjectRegistration").showModal());
            for (const id of ["v3ProjectRegistrationDismiss", "v3ProjectRegistrationClose"]) {
                addListener($(id), "click", () => $("v3ProjectRegistration").close());
            }
            addListener($("v3ProjectRegistration"), "close", () => host.clearTimeout(registrationTimer));
            addListener($("v3ProjectPickDirectory"), "click", () => registration.start().catch(onError));
            addListener($("v3ProjectCheckDirectory"), "click", () => registration.check().catch(onError));
            addListener($("v3ProjectRegistrationForm"), "submit", async event => {
                event.preventDefault();
                try {
                    const row = await registration.create($("v3ProjectRegistrationName").value);
                    if (!row || !valid()) return;
                    $("v3ProjectRegistration").close();
                    $("v3ProjectRegistrationName").value = "";
                    await loadProjects("local");
                    const project = {...row, id: idOf(row), source: "local"};
                    await onDraft(project);
                } catch (error) {
                    $("v3ProjectRegistrationStatus").textContent = error.message;
                    if (registration.value().phase === "CREATE_UNKNOWN") await loadProjects("local").catch(onError);
                }
            });
        }

        return {render, setCurrent, rememberAgent,
            async mount({remember = true, openConversation = true} = {}) {
                bindWorkspaceActions();
                const sources = ["local", "client"].map(async source => {
                    try {
                        const value = await request(sourcePaths[source] + "/capabilities", {source});
                        if (valid() && value?.enabled) {
                            capabilities[source] = value;
                            await loadProjects(source);
                        }
                    } catch (error) {
                        if (valid() && error.status !== 403 && error.status !== 404) onError(error);
                    }
                });
                await Promise.all([loadIndependent().catch(error => { if (valid()) onError(error); }), ...sources]);
                if (!valid()) return;
                mounted = true;
                render();
                bindRegistration();
                if (remember) await restore(openConversation).catch(error => {
                    if (valid() && error.status !== 403 && error.status !== 404) onError(error);
                });
            },
            async refresh(project) {
                if (project) await Promise.all([loadBranch(project), loadProjects(project.source)]);
                else await loadIndependent();
            },
            dispose() {
                stopped = true;
                menus.splice(0).forEach(remove => remove());
                host.clearTimeout(registrationTimer);
                host.clearTimeout(searchTimer);
                registration?.dispose();
                if ($("v3ProjectRegistration")?.open) $("v3ProjectRegistration").close();
                if (renameDialog?.open) renameDialog.close();
                if (deleteDialog?.open) deleteDialog.close();
                if (search.open) search.close();
                dialogHost.replaceChildren();
                if ($("v3NewLocalProject")) $("v3NewLocalProject").hidden = true;
                list?.replaceChildren();
                projectList.replaceChildren();
            }
        };
    }

    return {create, rootEntries, headersFor, conversationBase, requestPayload, threadAge};
});
