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
        trash: "M3 6h18M8 6V4h8v2M6 6l1 14h10l1-14",
        more: "M5 12h.01M12 12h.01M19 12h.01"
    };
    // 静态对话框放在侧栏之外。移动端侧栏关闭时会 inert，搜索快捷键仍需能打开对话框。
    const dialogs = `
        <dialog id="v3ConversationSearchDialog" class="v3-conversation-search" aria-labelledby="v3ConversationSearchTitle">
            <header>
                <div class="v3-search-heading">
                    <h2 id="v3ConversationSearchTitle">搜索项目与会话</h2>
                    <button id="v3ConversationSearchClose" class="v3-icon-button v3-search-close" type="button" aria-label="关闭搜索">
                        <svg viewBox="0 0 24 24" aria-hidden="true"><path d="m6 6 12 12M18 6 6 18"/></svg>
                    </button>
                </div>
                <div class="v3-search-field">
                    <svg viewBox="0 0 24 24" aria-hidden="true"><circle cx="10.5" cy="10.5" r="6.5"/><path d="m16 16 5 5"/></svg>
                    <input id="chatConversationSearch" type="search" role="combobox" aria-label="搜索关键词"
                           aria-describedby="v3ConversationSearchScope" aria-controls="v3ConversationSearchOptions"
                           aria-expanded="false" aria-autocomplete="list" placeholder="搜索项目、会话标题或正文"
                           maxlength="200" autocomplete="off" spellcheck="false" autofocus>
                </div>
                <p id="v3ConversationSearchScope">普通会话可搜标题和正文。项目和项目会话匹配侧栏已加载的名称或标题。</p>
            </header>
            <div class="v3-search-feedback">
                <p id="v3ConversationSearchStatus" role="status"></p>
                <button id="v3ConversationSearchRetry" class="v3-search-retry" type="button" hidden>重试</button>
            </div>
            <div id="v3ConversationSearchResults" class="v3-conversation-search-results">
                <div id="v3ConversationSearchOptions" role="listbox" aria-label="搜索结果" hidden></div>
            </div>
            <footer><span><kbd>↑</kbd> <kbd>↓</kbd> 选择</span><span><kbd>Enter</kbd> 打开</span><span><kbd>Esc</kbd> 关闭</span></footer>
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
            <header class="v3-project-registration-heading">
                <h2 id="v3ProjectRegistrationTitle">新建项目</h2>
                <button id="v3ProjectRegistrationDismiss" class="v3-icon-button" type="button" aria-label="关闭新建项目">
                    <svg viewBox="0 0 24 24" aria-hidden="true"><path d="m6 6 12 12M18 6 6 18"/></svg>
                </button>
            </header>
            <div id="v3ProjectRegistrationSourceSwitch" class="v3-project-source-switch" role="group" aria-label="项目来源" hidden>
                <button id="v3ProjectSourceLocal" class="button primary compact" type="button" aria-pressed="true">服务端本机目录</button>
                <button id="v3ProjectSourceClient" class="button ghost compact" type="button" aria-pressed="false">已配对电脑</button>
            </div>
            <form id="v3ProjectRegistrationForm">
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
            <form id="v3ClientProjectRegistrationForm" hidden>
                <p class="v3-project-registration-help">由目标已配对电脑上的用户确认文件夹；浏览器不提交本机绝对路径。</p>
                <div class="v3-project-registration-field">
                    <div class="v3-project-field-head">
                        <label for="v3ClientProjectDevice">执行电脑</label>
                        <button id="v3ClientProjectDevicesRefresh" class="button ghost compact" type="button">刷新设备</button>
                    </div>
                    <select id="v3ClientProjectDevice" required><option value="">正在读取已配对设备…</option></select>
                </div>
                <div class="v3-project-registration-field">
                    <label for="v3ClientProjectSuggestedName">建议项目名称（可选）</label>
                    <input id="v3ClientProjectSuggestedName" type="text" placeholder="留空则沿用目标目录名" maxlength="120" autocomplete="off">
                </div>
                <p id="v3ClientProjectRegistrationStatus" class="v3-project-registration-status" role="status" aria-live="polite"></p>
                <footer class="v3-project-registration-actions">
                    <button id="v3ClientProjectRegistrationClose" class="button ghost" type="button">取消</button>
                    <button id="v3ClientProjectPickBtn" class="button primary" type="submit" disabled>在目标电脑选择文件夹</button>
                </footer>
            </form>
        </dialog>
        <dialog id="v3ProjectManageDialog" class="v3-project-registration v3-project-manage-dialog" aria-labelledby="v3ProjectManageTitle">
            <header class="v3-project-registration-heading">
                <h2 id="v3ProjectManageTitle">项目设置</h2>
                <button id="v3ProjectManageDismiss" class="v3-icon-button" type="button" aria-label="关闭项目设置">
                    <svg viewBox="0 0 24 24" aria-hidden="true"><path d="m6 6 12 12M18 6 6 18"/></svg>
                </button>
            </header>
            <p id="v3ProjectManageMeta" class="v3-project-registration-help"></p>
            <form id="v3ProjectManageRenameForm" class="v3-project-manage-section">
                <div class="v3-project-registration-field">
                    <label for="v3ProjectManageName">项目名称</label>
                    <div class="v3-project-inline-row">
                        <input id="v3ProjectManageName" type="text" maxlength="120" autocomplete="off" required>
                        <button id="v3ProjectManageRenameSave" class="button primary compact" type="submit">保存名称</button>
                    </div>
                </div>
                <p id="v3ProjectManageRenameStatus" class="v3-project-registration-status" role="status" aria-live="polite"></p>
            </form>
            <section id="v3ProjectManageModelSection" class="v3-project-manage-section" aria-label="项目聊天模型">
                <div id="v3ProjectManageModelHost"></div>
            </section>
            <section id="v3ProjectManageArchiveSection" class="v3-project-manage-section v3-project-archive-section" aria-labelledby="v3ProjectManageArchiveHeading">
                <h3 id="v3ProjectManageArchiveHeading">归档项目</h3>
                <p class="v3-project-registration-help">归档后将从活动列表移出，本地文件与会话历史均保留；存在在途任务或未确认操作时请先停止并核对。</p>
                <label class="v3-project-archive-confirm"><input id="v3ProjectManageArchiveConfirm" type="checkbox"> <span>我已核对并确认归档该项目登记</span></label>
                <div class="v3-project-archive-actions">
                    <button id="v3ProjectManageArchiveBtn" class="button danger compact" type="button" disabled>归档项目</button>
                </div>
                <p id="v3ProjectManageArchiveStatus" class="v3-project-registration-status" role="status" aria-live="polite"></p>
            </section>
            <footer class="v3-project-registration-actions">
                <button id="v3ProjectManageClose" class="button ghost" type="button">关闭</button>
            </footer>
        </dialog>`;

    function rootEntries(threads, projects, query = "") {
        const search = query.trim().toLocaleLowerCase();
        return [...threads.map(thread => ({thread, date: thread.updatedAt, id: thread.id})),
            ...projects.map(project => ({project, date: project.updatedAt, id: projectKey(project)}))]
            .filter(row => !search || String(row.project?.name ?? row.thread?.title ?? "").toLocaleLowerCase().includes(search)
                || row.project?.matchedChild)
            .sort((a, b) => (Date.parse(b.date) || 0) - (Date.parse(a.date) || 0) || String(b.id).localeCompare(String(a.id)));
    }

    function requestPayload(input, localClient, project, mode, referencedPaths = []) {
        if (project?.source === "client" && localClient) throw new Error("设备项目使用已绑定的执行设备。");
        const refs = project && !localClient && Array.isArray(referencedPaths)
            ? [...new Set(referencedPaths.map(item => String(item || "").trim()).filter(Boolean))]
            : [];
        return {input, localClient, useSelectedAgent: true,
            ...(project && !localClient ? {projectAuthorizationMode: project.source === "client" ? "ASK_ON_EFFECT" : mode} : {}),
            ...(refs.length ? {referencedPaths: refs} : {})};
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

    const asArray = page => Array.isArray(page) ? page : Array.isArray(page?.items) ? page.items : [];

    function createServerConversationSearch({host, request, changed}) {
        let timer, revision = 0;
        let state = {query: "", status: "idle", items: [], failure: ""};

        function reset() {
            host.clearTimeout(timer);
            revision += 1;
            state = {query: "", status: "idle", items: [], failure: ""};
        }

        function search(input, {retry = false} = {}) {
            const query = input.trim();
            if (query === state.query && !retry) return;
            reset();
            if (!query) {
                changed();
                return;
            }
            const current = revision;
            state = {query, status: "loading", items: [], failure: ""};
            changed();

            const load = async () => {
                let result;
                try {
                    result = await request("/api/conversations?limit=" + LIMIT + "&q=" + encodeURIComponent(query));
                } catch (error) {
                    if (current !== revision) return;
                    // 诊断字段来自统一 API 客户端。仅显示约定格式的字段，避免把上游响应正文带入弹框。
                    const cause = error?.status === 403 ? "当前账号无权搜索普通会话。" : "普通会话搜索失败。";
                    const code = /^[A-Z0-9_]{1,80}$/.test(error?.code ?? "") ? "错误码 " + error.code : "";
                    const id = /^[A-Za-z0-9_-]{1,80}$/.test(error?.errorId ?? "") ? "错误编号 " + error.errorId : "";
                    const failure = [cause, code, id].filter(Boolean).join(" ");
                    state = {query, status: "failed", items: [], failure};
                    changed();
                    return;
                }
                if (current !== revision) return;
                state = {query, status: "loaded", items: asArray(result), failure: ""};
                changed();
            };
            if (retry) return load();
            timer = host.setTimeout(load, 220);
        }

        return {search, reset, value: () => state};
    }

    function create({document, host, api, isCurrent, onSelect, onDraft, onRename, onDelete, onProjectUpdated, onError, localProjects, storageKey}) {
        const $ = id => document.getElementById(id);
        const list = $("chatConversationList");
        const projectList = $("v3SidebarProjects");
        const dialogHost = $("v3SidebarDialogs");
        dialogHost.innerHTML = dialogs;
        const search = $("v3ConversationSearchDialog");
        const searchInput = $("chatConversationSearch");
        const searchResults = $("v3ConversationSearchResults");
        const searchOptions = $("v3ConversationSearchOptions");
        const searchStatus = $("v3ConversationSearchStatus");
        const searchRetry = $("v3ConversationSearchRetry");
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
            if (name === "more") {
                // 使用实心圆形而非零高度 h.01 路径，避免小尺寸下抗锯齿退化或边界高度为 0 导致不可见。
                for (const cx of ["5", "12", "19"]) {
                    const dot = document.createElementNS(namespace, "circle");
                    dot.setAttribute("cx", cx);
                    dot.setAttribute("cy", "12");
                    dot.setAttribute("r", "1.85");
                    dot.setAttribute("fill", "currentColor");
                    dot.setAttribute("stroke", "none");
                    svg.append(dot);
                }
                return svg;
            }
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
        let loading = false, mounted = false, registrationTimer = null, capabilities = {}, showArchived = false;
        let searchActiveKey = "", searchItems = [], searchComposing = false, searchReturnFocus = null;
        let pendingRenameThread = null, pendingDeleteThread = null;
        let managedProject = null, managedProjectModel = null, manageRevision = 0;
        let registrationSource = "local", clientSelectionRevision = 0, clientDevices = [];
        const projects = new Map(), branches = new Map(), expanded = new Set(), menus = [], archiveLocks = new Set();
        const valid = () => !stopped && isCurrent();
        const request = (path, project, options = {}) =>
            api.request(path, {...options, headers: {...options.headers, ...headersFor(project)}});
        const merge = (existing, incoming) => [...new Map([...existing, ...incoming].map(row => [row.id, row])).values()];
        const serverSearch = createServerConversationSearch({host, request: path => request(path, null), changed() {
            if (search.open && valid()) renderSearch();
        }});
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

        function replaceCachedProject(updated) {
            if (!updated?.id || !updated?.source) return;
            const page = projects.get(updated.source);
            if (!page) return;
            const exists = page.rows.some(item => item.id === updated.id);
            page.rows = exists
                ? page.rows.map(item => item.id === updated.id ? {...item, ...updated} : item)
                : [updated, ...page.rows];
        }

        function disposeManagedProjectModel() {
            managedProjectModel?.dispose?.();
            managedProjectModel = null;
            $("v3ProjectManageModelHost")?.replaceChildren();
        }

        function updateManageDialogMeta(project) {
            const meta = $("v3ProjectManageMeta");
            if (!meta || !project) return;
            const sourceText = project.source === "client"
                ? `配对设备项目${project.deviceId ? ` · 设备 ${String(project.deviceId).slice(0, 8)}` : ""}`
                : "服务端本机项目";
            const stateText = project.state === "ARCHIVED" ? "已归档（只读）" : "活动中";
            const versionText = Number.isSafeInteger(project.version) ? ` · 版本 ${project.version}` : "";
            meta.textContent = `${sourceText} · ${stateText}${versionText}`;
        }

        async function openProjectManage(project) {
            const dialog = $("v3ProjectManageDialog");
            if (!valid() || !dialog || !project?.id || !Object.hasOwn(sourcePaths, project.source)) return;
            const stamp = ++manageRevision;
            disposeManagedProjectModel();
            let current = project;
            // 打开管理弹窗前向服务端核对最新元数据与版本号，避免使用侧栏缓存的旧版本提交重命名或归档。
            try {
                const fresh = await request(`${sourcePaths[project.source]}/${encodeURIComponent(project.id)}`, project);
                if (!valid() || stamp !== manageRevision) return;
                if (fresh && idOf(fresh)) {
                    current = {...project, ...fresh, id: idOf(fresh), source: project.source};
                    replaceCachedProject(current);
                    render();
                }
            } catch (error) {
                if (!valid() || stamp !== manageRevision) return;
                onError?.(error);
                return;
            }
            managedProject = current;
            const archived = current.state === "ARCHIVED";
            const key = projectKey(current);
            const name = current.name || current.displayName || "项目";
            $("v3ProjectManageTitle").textContent = `项目设置 · ${name}`;
            updateManageDialogMeta(current);
            $("v3ProjectManageName").value = name;
            $("v3ProjectManageName").disabled = archived;
            $("v3ProjectManageRenameSave").disabled = archived;
            $("v3ProjectManageRenameStatus").textContent = archived ? "已归档项目不支持修改名称。" : "";
            $("v3ProjectManageRenameStatus").dataset.phase = "";
            $("v3ProjectManageArchiveSection").hidden = archived;
            $("v3ProjectManageArchiveConfirm").checked = false;
            $("v3ProjectManageArchiveConfirm").disabled = archived || archiveLocks.has(key);
            $("v3ProjectManageArchiveBtn").disabled = true;
            $("v3ProjectManageArchiveStatus").textContent = archiveLocks.has(key)
                ? "上次归档结果尚未确认，请关闭并刷新列表核对，不会自动重复归档。" : "";
            $("v3ProjectManageArchiveStatus").dataset.phase = archiveLocks.has(key) ? "UNKNOWN" : "";
            if (host.CmAgentV3ProjectModelConfiguration && $("v3ProjectManageModelHost")) {
                managedProjectModel = host.CmAgentV3ProjectModelConfiguration.create({
                    document,
                    container: $("v3ProjectManageModelHost"),
                    request: (path, options) => request(path, current, options),
                    isCurrent: () => valid() && stamp === manageRevision && dialog.open,
                    project: current,
                    kind: current.source
                });
                void managedProjectModel.load();
            }
            if (!dialog.open) dialog.showModal();
            if (!archived) $("v3ProjectManageName").focus();
            else $("v3ProjectManageClose")?.focus();
        }

        function projectRow(project) {
            const group = document.createElement("div");
            group.className = "v3-unified-project";
            const key = projectKey(project), open = expanded.has(key);
            const branch = branches.get(key);
            const name = project.name || project.displayName || "项目";
            const shell = document.createElement("div");
            shell.className = "v3-project-row-shell" + (sameProject(scope, project) ? " active" : "");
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
            const actions = document.createElement("div");
            actions.className = "v3-project-row-actions";
            const manageBtn = button("", "v3-icon-button v3-thread-action v3-project-manage-btn", () => openProjectManage(project));
            manageBtn.setAttribute("aria-label", `管理项目 ${name}`);
            manageBtn.title = "项目设置与管理";
            manageBtn.append(icon("more"));
            actions.append(manageBtn);
            shell.append(row, actions);
            group.append(shell);
            if (open) {
                const nested = document.createElement("div");
                nested.className = "v3-project-threads";
                for (const thread of branch?.rows || []) nested.append(threadButton(thread, project));
                if (branch?.busy && !branch.loaded) nested.append(label("p", "正在加载会话…", "v3-sidebar-empty"));
                if (branch?.cursor) nested.append(button("加载更多会话", "v3-project-thread", () => loadBranch(project, true)));
                const canCreateThread = project.state !== "ARCHIVED" && (
                    (project.source === "local" && capabilities.local?.conversations === true)
                    || (project.source === "client" && capabilities.client?.conversations === true)
                );
                if (canCreateThread) {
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
            const allProjects = [...projects.values()].flatMap(page => page.rows);
            const archivedCount = allProjects.filter(project => project.state === "ARCHIVED").length;
            const visibleProjects = allProjects.filter(project =>
                project.state !== "ARCHIVED" || showArchived || sameProject(scope, project));
            const entries = rootEntries(independent, visibleProjects);
            projectList.replaceChildren(...entries.filter(row => row.project).map(row => projectRow(row.project)));
            list.replaceChildren(...entries.filter(row => row.thread).map(row => threadButton(row.thread, null)));
            if (!projectList.childElementCount)
                projectList.append(label("p", mounted ? (archivedCount ? "暂无活动项目。" : "暂无可见项目。") : "正在加载项目…", "v3-sidebar-empty"));
            if (loading && !list.childElementCount) list.append(label("p", "正在加载会话…", "v3-sidebar-empty"));
            if (cursor) list.append(button("加载更多会话", "v3-project-thread", () => loadIndependent(true)));
            for (const [source, page] of projects) {
                if (page.cursor) projectList.append(button(source === "client" ? "加载更多设备项目" : "加载更多本地项目",
                    "v3-project-thread", () => loadProjects(source, true)));
            }
            if (archivedCount > 0) {
                const toggle = button(showArchived ? "隐藏已归档项目" : `显示已归档项目（${archivedCount}）`,
                    "v3-project-thread v3-archived-toggle", () => {
                        showArchived = !showArchived;
                        render();
                    });
                toggle.id = "v3SidebarArchivedToggle";
                projectList.append(toggle);
            }
            if (focusKey) [...document.querySelectorAll("#v3UnifiedConversationNavigation [data-sidebar-key]")]
                .find(node => node.dataset.sidebarKey === focusKey)?.focus({preventScroll: true});
            if (search.open) renderSearch();
        }

        function selectSearchResult(item, scroll = false) {
            const previous = searchOptions.querySelector('[aria-selected="true"]');
            if (previous && previous !== item) previous.setAttribute("aria-selected", "false");
            searchActiveKey = item?.dataset.searchKey || "";
            if (!item) {
                searchInput.removeAttribute("aria-activedescendant");
                return;
            }
            item.setAttribute("aria-selected", "true");
            searchInput.setAttribute("aria-activedescendant", item.id);
            if (scroll) item.scrollIntoView({block: "nearest", inline: "nearest"});
        }

        function renderSearch() {
            const {query, status, items, failure} = serverSearch.value();
            const term = query.toLocaleLowerCase();
            const roots = [...projects.values()].flatMap(page => page.rows);
            const matches = value => String(value || "").toLocaleLowerCase().includes(term);
            const standalone = new Map();
            for (const thread of independent) {
                if (!term || matches(thread.title)) standalone.set(thread.id, {thread, detail: "普通会话"});
            }
            for (const thread of items) {
                if (!standalone.has(thread.id)) standalone.set(thread.id, {thread,
                    detail: matches(thread.title) ? "普通会话" : "普通会话 · 正文命中"});
            }
            const results = [...standalone.values(), ...roots.flatMap(project => {
                const name = project.name || project.displayName || "项目";
                return (branches.get(projectKey(project))?.rows || [])
                    .filter(thread => matches(thread.title) || matches(name))
                    .map(thread => ({thread, project, detail: name}));
            })];
            results.sort((a, b) => (Date.parse(b.thread.updatedAt) || 0) - (Date.parse(a.thread.updatedAt) || 0));

            searchItems = [];
            const row = (key, name, detail, kind, select) => {
                const item = button("", "v3-search-result", async () => {
                    closeSearch();
                    await select();
                });
                item.id = "v3ConversationSearchOption-" + searchItems.length;
                item.tabIndex = -1;
                item.dataset.searchKey = key;
                item.setAttribute("role", "option");
                item.setAttribute("aria-selected", "false");
                const content = label("span", "", "v3-search-result-text");
                const title = label("span", name, "v3-search-title");
                const meta = label("span", detail, "v3-search-detail");
                title.title = name;
                meta.title = detail;
                content.append(title, meta);
                item.append(icon(kind), content);
                searchItems.push(item);
                return item;
            };
            const group = (name, rows) => {
                const section = label("div", "", "v3-search-group");
                section.setAttribute("role", "group");
                section.setAttribute("aria-label", name);
                const heading = label("h3", name, "v3-search-group-label");
                heading.setAttribute("aria-hidden", "true");
                section.append(heading, ...rows);
                return section;
            };
            const matchingProjects = (term ? roots.filter(project => matches(project.name || project.displayName)) : [])
                .map(project => row("project:" + projectKey(project), project.name || project.displayName || "项目",
                    project.source === "client" ? "配对设备项目" : "本机项目", "folder", async () => {
                        expanded.add(projectKey(project));
                        host.CmAgentV3?.openNavigation();
                        render();
                        if (!branches.get(projectKey(project))?.loaded) await loadBranch(project);
                    }));
            const threads = results.map(({thread, project, detail}) => row(
                "thread:" + projectKey(project) + ":" + thread.id, thread.title || "新会话",
                detail, "thread", () => onSelect(thread.id, project || null)));
            const groups = [];
            if (matchingProjects.length) groups.push(group("项目", matchingProjects));
            if (threads.length) groups.push(group("会话", threads));
            searchOptions.replaceChildren(...groups);
            searchOptions.hidden = !searchItems.length;
            searchInput.setAttribute("aria-expanded", String(!!searchItems.length));
            selectSearchResult(searchItems.find(item => item.dataset.searchKey === searchActiveKey), !!searchActiveKey);

            const message = status === "failed" ? failure : status === "loading" ? "正在搜索普通会话…"
                : !searchItems.length ? (term ? "未找到匹配的项目或会话。" : "暂无已加载的会话。") : "";
            if (searchStatus.textContent !== message) searchStatus.textContent = message;
            searchStatus.dataset.state = status;
            searchRetry.hidden = status !== "failed";
        }

        function submitSearch({retry = false} = {}) {
            if (!search.open || !valid() || searchComposing) return;
            if (searchInput.value.trim() !== serverSearch.value().query) {
                searchActiveKey = "";
                searchResults.scrollTop = 0;
            }
            return serverSearch.search(searchInput.value, {retry});
        }

        function openSearch(opener = document.activeElement) {
            if (!valid() || search.open) return;
            searchReturnFocus = opener;
            serverSearch.reset();
            searchInput.value = "";
            searchActiveKey = "";
            renderSearch();
            search.showModal();
            searchResults.scrollTop = 0;
            searchInput.focus();
        }

        function restoreSearchFocus() {
            if (search.open || !searchReturnFocus) return;
            serverSearch.reset();
            searchComposing = false;
            const previous = searchReturnFocus;
            searchReturnFocus = null;
            const key = previous.dataset?.sidebarKey;
            const replacement = !previous.isConnected && key
                ? [...document.querySelectorAll("#v3UnifiedConversationNavigation [data-sidebar-key]")]
                    .find(node => node.dataset.sidebarKey === key)
                : null;
            const target = [previous, replacement, $("v3FindConversation"), $("v3NavToggle")].find(node =>
                node && node !== document.body && node !== document.documentElement && node.isConnected
                && !node.closest("[inert]") && node.getClientRects().length);
            if (valid()) target?.focus({preventScroll: true});
        }

        function closeSearch() {
            if (!search.open) return;
            search.close();
            restoreSearchFocus();
        }

        function searchKeydown(event) {
            if (event.defaultPrevented || event.isComposing || searchComposing || event.keyCode === 229) return;
            if (event.key === "Escape") {
                // 搜索框原生会先清空文本；侧栏约定 Escape 直接关闭搜索。
                event.preventDefault();
                closeSearch();
                return;
            }
            if (event.target !== searchInput || !searchItems.length || event.altKey || event.ctrlKey
                    || event.metaKey || event.shiftKey) return;
            const index = searchItems.findIndex(item => item.dataset.searchKey === searchActiveKey);
            const count = searchItems.length;
            if (event.key === "Enter") {
                event.preventDefault();
                searchItems[Math.max(0, index)].click();
            } else if (event.key === "ArrowDown" || event.key === "ArrowUp") {
                event.preventDefault();
                const next = event.key === "ArrowDown" ? (index + 1) % count : (index <= 0 ? count - 1 : index - 1);
                selectSearchResult(searchItems[next], true);
            }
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
            addListener($("v3NewConversation"), "click", event => {
                if (event.ctrlKey || event.metaKey || event.shiftKey || event.altKey || event.button !== 0) return;
                event.preventDefault();
                start();
            });
            addListener($("v3FindConversation"), "click", event => {
                event.preventDefault();
                openSearch(event.currentTarget);
            });
            addListener($("v3ConversationSearchClose"), "click", closeSearch);
            addListener(search, "close", restoreSearchFocus);
            addListener(search, "cancel", event => {
                if (searchComposing) event.preventDefault();
            });
            addListener(searchInput, "compositionstart", () => { searchComposing = true; });
            addListener(searchInput, "compositionend", () => {
                searchComposing = false;
                submitSearch();
            });
            addListener(searchInput, "input", event => {
                if (!event.isComposing) submitSearch();
            });
            addListener(searchRetry, "click", () => {
                searchInput.focus();
                submitSearch({retry: true});
            });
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
            addListener(search, "keydown", searchKeydown);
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
        async function loadClientRegistrationDevices() {
            const select = $("v3ClientProjectDevice");
            const status = $("v3ClientProjectRegistrationStatus");
            const submit = $("v3ClientProjectPickBtn");
            if (!select || !valid()) return;
            submit.disabled = true;
            status.textContent = "正在读取已配对设备…";
            status.dataset.phase = "";
            try {
                const listResult = await request("/api/local-client/devices", {source: "client"});
                if (!valid()) return;
                clientDevices = Array.isArray(listResult) ? listResult.filter(device => device.state === "ACTIVE") : [];
                select.replaceChildren();
                if (!clientDevices.length) {
                    const empty = document.createElement("option");
                    empty.value = "";
                    empty.textContent = "尚无已配对活动设备（请先在本机客户端页配对）";
                    select.append(empty);
                    status.textContent = "暂无可用的已配对活动设备。";
                    return;
                }
                for (const device of clientDevices) {
                    const option = document.createElement("option");
                    option.value = device.deviceId;
                    option.textContent = device.displayName || device.deviceId;
                    select.append(option);
                }
                select.value = clientDevices[0].deviceId;
                submit.disabled = false;
                status.textContent = "选择目标电脑后点击下方按钮，在目标电脑确认目录。";
            } catch (error) {
                if (!valid()) return;
                status.textContent = error.message;
                status.dataset.phase = "FAILED";
            }
        }

        function switchRegistrationSource(nextSource) {
            const canLocal = Boolean(registration && capabilities.local?.canRegister);
            const canClient = Boolean(capabilities.client?.enabled && host.CmAgentClientProjects);
            registrationSource = nextSource === "client" && canClient ? "client" : canLocal ? "local" : "client";
            const client = registrationSource === "client";
            $("v3ProjectRegistrationForm").hidden = client;
            $("v3ClientProjectRegistrationForm").hidden = !client;
            $("v3ProjectSourceLocal").setAttribute("aria-pressed", String(!client));
            $("v3ProjectSourceClient").setAttribute("aria-pressed", String(client));
            $("v3ProjectSourceLocal").className = client ? "button ghost compact" : "button primary compact";
            $("v3ProjectSourceClient").className = client ? "button primary compact" : "button ghost compact";
            if (client) void loadClientRegistrationDevices();
        }

        function bindProjectManagementDialog() {
            const dialog = $("v3ProjectManageDialog");
            if (!dialog) return;
            for (const id of ["v3ProjectManageDismiss", "v3ProjectManageClose"]) {
                addListener($(id), "click", () => dialog.close());
            }
            addListener(dialog, "close", () => {
                manageRevision++;
                disposeManagedProjectModel();
                managedProject = null;
            });
            addListener($("v3ProjectManageArchiveConfirm"), "change", event => {
                const key = projectKey(managedProject);
                $("v3ProjectManageArchiveBtn").disabled = !managedProject || managedProject.state !== "ACTIVE"
                    || !event.target.checked || archiveLocks.has(key);
            });
            addListener($("v3ProjectManageRenameForm"), "submit", async event => {
                event.preventDefault();
                if (!valid() || !managedProject || managedProject.state !== "ACTIVE") return;
                const target = managedProject, stamp = manageRevision;
                const name = $("v3ProjectManageName").value.trim();
                const statusNode = $("v3ProjectManageRenameStatus");
                if (!name || name.length > 120) {
                    statusNode.textContent = "请输入1至120字的项目名称。";
                    statusNode.dataset.phase = "FAILED";
                    return;
                }
                const saveBtn = $("v3ProjectManageRenameSave");
                saveBtn.disabled = true;
                statusNode.textContent = "正在保存项目名称…";
                statusNode.dataset.phase = "";
                try {
                    const updated = await request(`${sourcePaths[target.source]}/${encodeURIComponent(target.id)}`, target, {
                        method: "PATCH",
                        body: JSON.stringify({expectedVersion: target.version, name})
                    });
                    if (!valid() || stamp !== manageRevision) return;
                    const normalized = {...target, ...updated, id: idOf(updated) || target.id, source: target.source};
                    managedProject = normalized;
                    replaceCachedProject(normalized);
                    $("v3ProjectManageTitle").textContent = `项目设置 · ${normalized.name}`;
                    updateManageDialogMeta(normalized);
                    render();
                    statusNode.textContent = "项目名称已更新。";
                    statusNode.dataset.phase = "SELECTED";
                    await Promise.resolve(onProjectUpdated?.(normalized));
                } catch (error) {
                    if (!valid() || stamp !== manageRevision) return;
                    statusNode.textContent = `${error.message} 请关闭并重新打开项目设置核对最新状态。`;
                    statusNode.dataset.phase = "FAILED";
                } finally {
                    if (valid() && stamp === manageRevision && managedProject?.state === "ACTIVE") saveBtn.disabled = false;
                }
            });
            addListener($("v3ProjectManageArchiveBtn"), "click", async () => {
                if (!valid() || !managedProject || managedProject.state !== "ACTIVE"
                        || !$("v3ProjectManageArchiveConfirm").checked) return;
                const target = managedProject, key = projectKey(target), stamp = manageRevision;
                if (archiveLocks.has(key)) return;
                archiveLocks.add(key);
                $("v3ProjectManageArchiveBtn").disabled = true;
                $("v3ProjectManageArchiveConfirm").disabled = true;
                const statusNode = $("v3ProjectManageArchiveStatus");
                statusNode.textContent = "正在归档项目登记，本地目录与历史会保留…";
                statusNode.dataset.phase = "";
                try {
                    const result = await request(`${sourcePaths[target.source]}/${encodeURIComponent(target.id)}/archive`, target, {
                        method: "POST",
                        body: JSON.stringify({expectedVersion: target.version})
                    });
                    if (!valid()) return;
                    archiveLocks.delete(key);
                    const archivedProject = {...target, ...result, id: idOf(result) || target.id, state: "ARCHIVED", source: target.source};
                    replaceCachedProject(archivedProject);
                    render();
                    await Promise.resolve(onProjectUpdated?.(archivedProject));
                    if (stamp === manageRevision && dialog.open) dialog.close();
                } catch (error) {
                    if (!valid()) return;
                    // 仅对明确 4xx 客户端校验/冲突解锁，网络未知继续锁定防止重复提交归档。
                    if ([400, 403, 404, 409].includes(error.status)) archiveLocks.delete(key);
                    if (stamp !== manageRevision) return;
                    const unknownSuffix = archiveLocks.has(key) ? " 结果尚未确认，请关闭后刷新核对，不会自动再次归档。" : "";
                    statusNode.textContent = `${error.message}${unknownSuffix}`;
                    statusNode.dataset.phase = archiveLocks.has(key) ? "UNKNOWN" : "FAILED";
                    $("v3ProjectManageArchiveConfirm").disabled = archiveLocks.has(key);
                    $("v3ProjectManageArchiveBtn").disabled = archiveLocks.has(key) || !$("v3ProjectManageArchiveConfirm").checked;
                }
            });
        }

        function bindRegistration() {
            const canLocal = Boolean(registration && capabilities.local?.canRegister);
            const canClient = Boolean(capabilities.client?.enabled && host.CmAgentClientProjects);
            if (!canLocal && !canClient) return;
            $("v3NewLocalProject").hidden = false;
            $("v3ProjectRegistrationSourceSwitch").hidden = !(canLocal && canClient);
            addListener($("v3NewLocalProject"), "click", () => {
                switchRegistrationSource(canLocal ? "local" : "client");
                $("v3ProjectRegistration").showModal();
            });
            addListener($("v3ProjectSourceLocal"), "click", () => switchRegistrationSource("local"));
            addListener($("v3ProjectSourceClient"), "click", () => switchRegistrationSource("client"));
            for (const id of ["v3ProjectRegistrationDismiss", "v3ProjectRegistrationClose", "v3ClientProjectRegistrationClose"]) {
                addListener($(id), "click", () => $("v3ProjectRegistration").close());
            }
            addListener($("v3ProjectRegistration"), "close", () => {
                host.clearTimeout(registrationTimer);
                clientSelectionRevision++;
            });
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
            addListener($("v3ClientProjectDevicesRefresh"), "click", () => void loadClientRegistrationDevices());
            addListener($("v3ClientProjectRegistrationForm"), "submit", async event => {
                event.preventDefault();
                const deviceId = $("v3ClientProjectDevice").value;
                const statusNode = $("v3ClientProjectRegistrationStatus");
                const submitBtn = $("v3ClientProjectPickBtn");
                if (!deviceId) {
                    statusNode.textContent = "请先选择一台活动设备。";
                    statusNode.dataset.phase = "FAILED";
                    return;
                }
                const stamp = ++clientSelectionRevision;
                submitBtn.disabled = true;
                try {
                    const requestId = host.CmAgentClientProjects.createRequestId(host.crypto);
                    const suggestedName = $("v3ClientProjectSuggestedName").value.trim();
                    statusNode.textContent = "等待目标电脑打开文件夹选择器…";
                    statusNode.dataset.phase = "";
                    const task = await request("/api/client-projects/selections", {source: "client"}, {
                        method: "POST",
                        body: JSON.stringify({requestId, deviceId, ...(suggestedName ? {suggestedName} : {})})
                    });
                    if (!valid() || stamp !== clientSelectionRevision) return;
                    if (task?.requestId !== requestId) throw new Error("设备选择任务编号不匹配。");
                    statusNode.textContent = `请在目标电脑核对请求编号 ${requestId}，然后确认选择文件夹。`;
                    const result = await host.CmAgentClientProjects.waitForTask({
                        request: path => request(path, {source: "client"}),
                        task, host,
                        valid: () => valid() && stamp === clientSelectionRevision && $("v3ProjectRegistration").open,
                        statusPath: id => `/api/client-projects/selections/${encodeURIComponent(id)}`
                    });
                    if (!valid() || stamp !== clientSelectionRevision) return;
                    if (!result?.project) throw new Error("目录已选择，但项目登记结果不完整。");
                    $("v3ProjectRegistration").close();
                    $("v3ClientProjectSuggestedName").value = "";
                    await loadProjects("client");
                    const project = {...result.project, id: idOf(result.project), source: "client"};
                    expanded.add(projectKey(project));
                    render();
                    await onDraft(project);
                } catch (error) {
                    if (!valid() || stamp !== clientSelectionRevision) return;
                    statusNode.textContent = error.message;
                    statusNode.dataset.phase = "FAILED";
                } finally {
                    if (valid() && stamp === clientSelectionRevision) submitBtn.disabled = !clientDevices.length;
                }
            });
        }

        async function openProjectById(source, id) {
            if (!valid() || !Object.hasOwn(sourcePaths, source) || !id) return false;
            const rows = projects.get(source)?.rows || [];
            let project = rows.find(row => row.id === id);
            if (!project) {
                const fetched = await request(`${sourcePaths[source]}/${encodeURIComponent(id)}`, {source});
                if (!valid() || !fetched) return false;
                project = {...fetched, id: idOf(fetched) || id, source};
                if (!projects.has(source)) projects.set(source, {rows: [], cursor: null});
                replaceCachedProject(project);
            }
            if (project.state === "ARCHIVED") showArchived = true;
            expanded.add(projectKey(project));
            render();
            await loadBranch(project);
            if (!valid()) return false;
            const firstThread = branches.get(projectKey(project))?.rows?.[0];
            if (firstThread) await onSelect(firstThread.id, project);
            else if (project.state !== "ARCHIVED") await onDraft(project);
            else setCurrent("", project);
            return true;
        }

        return {render, setCurrent, rememberAgent, openProjectManage, openProjectById,
            async mount({remember = true, openConversation = true} = {}) {
                bindWorkspaceActions();
                bindProjectManagementDialog();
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
                manageRevision++;
                clientSelectionRevision++;
                menus.splice(0).forEach(remove => remove());
                host.clearTimeout(registrationTimer);
                serverSearch.reset();
                registration?.dispose();
                disposeManagedProjectModel();
                archiveLocks.clear();
                if ($("v3ProjectRegistration")?.open) $("v3ProjectRegistration").close();
                if ($("v3ProjectManageDialog")?.open) $("v3ProjectManageDialog").close();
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

    return {create, createServerConversationSearch, rootEntries, headersFor, conversationBase, requestPayload, threadAge};
});
