(function (root, factory) {
    const exported = factory();
    if (typeof module === "object" && module.exports) module.exports = exported;
    else root.CmAgentV3Chat = exported.createWorkspaceAdapter({document: root.document, host: root});
})(typeof globalThis === "object" ? globalThis : this, function () {
    "use strict";

    const views = {
        home: {title: "新标签页", icon: "overview"},
        settings: {title: "资料与权限", icon: "model-configs", hint: "核对执行配置"},
        files: {title: "文件与资料", icon: "folder", hint: "参考资料与项目文件"},
        approvals: {title: "变更与审批", icon: "audit", hint: "核对待办与历史"},
        runs: {title: "运行记录", icon: "runs", hint: "状态与受控操作"}
    };

    /**
     * 只调整真实业务节点的位置，不持有认证、正文、审批参数或请求状态。
     * 占位节点让借出的控件在换项目、退出与跨页前同步回到原实例，
     * 既保留原事件监听，也让旧业务模块能按原有生命周期清理敏感内容。
     */
    function createWorkspaceAdapter({document, host = globalThis} = {}) {
        const $ = id => document?.getElementById(id);
        const unified = () => Boolean($("v3UnifiedConversationNavigation"));
        let active = false, observer = null, pendingBefore = false;
        let selectedTab = null, nextTabId = 0, menuOpen = false, lastScope = "", lastMenuSignature = "";
        let activeFilesTab = "project";
        const openTabs = [];
        const borrowed = [], projectBorrowed = [], listeners = [], created = [];
        let groups = null, tabs = null, searchInput = null, searchResults = null;
        let projectResource = null, projectManageResource = null, projectFiles = null, ordinaryNotice = null, projectNotice = null;
        let filePreview = null, workspacePreview = null, referenceHandler = null, manageProjectHandler = null, clearWorkspaceHandler = null;

        function listen(node, name, action, options) {
            if (!node) return;
            node.addEventListener(name, action, options);
            listeners.push(() => node.removeEventListener(name, action, options));
        }
        function node(tag, text, className) {
            const value = document.createElement(tag);
            if (text) value.textContent = text;
            if (className) value.className = className;
            return value;
        }
        function hide(value, hidden) {
            if (value && value.hidden !== hidden) value.hidden = hidden;
        }
        function borrow(value, target, records = borrowed) {
            if (!value || !target || !value.parentNode || records.some(record => record.value === value)) return;
            const marker = document.createComment("V3 工作区控件原位置");
            value.parentNode.insertBefore(marker, value);
            records.push({value, marker});
            target.append(value);
        }
        function restore(records) {
            for (const {value, marker} of records.splice(0).reverse()) {
                if (marker.parentNode) marker.parentNode.insertBefore(value, marker);
                else value.remove();
                marker.remove();
            }
        }
        function section(id, title) {
            const value = node("section", "", "v3-chat-context-section");
            value.id = id;
            if (title) value.append(node("h3", title));
            $("v3ContextBody").append(value);
            created.push(value);
            return value;
        }
        function isProject() { return Boolean($("projectChatWorkspace") && !$("projectChatWorkspace").hidden); }
        function chatScope() {
            const explicit = document?.body?.dataset?.chatScope;
            if (explicit === "ordinary" || explicit === "project-local" || explicit === "project-client") return explicit;
            // 旧版非统一夹具未设置显式作用域时，回退检查项目容器显隐以保持兼容。
            const activeProject = $("v3UnifiedProjectContext");
            if (activeProject && !activeProject.hidden) return "project-local";
            return isProject() ? "project-local" : "ordinary";
        }
        function setFilesTab(tab, focus = false) {
            activeFilesTab = tab === "reference" ? "reference" : "project";
            if (!groups?.filesTabProject || !groups?.filesTabReference) return;
            const projectSelected = activeFilesTab === "project";
            groups.filesTabProject.setAttribute("aria-selected", String(projectSelected));
            groups.filesTabProject.tabIndex = projectSelected ? 0 : -1;
            groups.filesTabProject.classList.toggle("is-active", projectSelected);
            groups.filesTabReference.setAttribute("aria-selected", String(!projectSelected));
            groups.filesTabReference.tabIndex = projectSelected ? -1 : 0;
            groups.filesTabReference.classList.toggle("is-active", !projectSelected);
            if (focus) (projectSelected ? groups.filesTabProject : groups.filesTabReference).focus?.();
        }
        function openProjectSearch(query = "") {
            const trimmed = typeof query === "string" ? query.trim() : "";
            setFilesTab("project");
            if (trimmed) filePreview?.focusSearch?.(trimmed);
            openView("files", true, false);
            sync();
            if (!trimmed) filePreview?.focusSearch?.("");
            else $("v3ProjectFileFilter")?.focus?.();
        }
        function openWorkspaceSearch(query = "") {
            const trimmed = typeof query === "string" ? query.trim() : "";
            if (chatScope() !== "ordinary") setFilesTab("reference");
            if (trimmed) workspacePreview?.focusSearch?.(trimmed);
            openView("files", true, false);
            sync();
            if (!trimmed) workspacePreview?.focusSearch?.("");
            else $("v3WorkspaceFileFilter")?.focus?.();
        }
        function openReferenceFiles(focus = false) {
            if (chatScope() !== "ordinary") setFilesTab("reference");
            openView("files", true, focus);
            sync();
        }
        function openWorkspaceDialog(source) {
            const choose = $("chatWorkspaceChoose");
            if (!choose || choose.disabled) {
                openReferenceFiles(true);
                return;
            }
            choose.click();
            if (source === "server") $("chatWorkspaceServer")?.click();
            else if (source === "computer") $("chatWorkspaceComputer")?.click();
        }
        function workspaceCardMeta() {
            const card = $("v3OrdinaryWorkspaceContext");
            const choose = $("chatWorkspaceChoose"), renew = $("chatWorkspaceNew");
            const state = card?.dataset?.workspaceState
                || (choose && !choose.disabled ? "editable" : renew && !renew.hidden ? "locked" : "loading");
            const mode = card?.dataset?.workspaceMode || "";
            const name = card?.dataset?.workspaceName || "";
            const paused = card?.dataset?.workspacePaused === "true";
            const deferred = card?.dataset?.workspaceDeferred === "true";
            const attached = mode === "SELECTED" || mode === "IMPORTED";
            return {state, mode, name, paused, deferred, attached};
        }
        function menuSignature() {
            const scope = chatScope();
            const href = $("v3UnifiedProjectFiles")?.getAttribute("href") || "";
            const title = $("chatCurrentAgent")?.textContent || "";
            const ws = workspaceCardMeta();
            return [
                scope,
                title,
                href,
                ws.state,
                ws.mode,
                ws.name,
                ws.paused,
                ws.deferred,
                $("chatWorkspaceSummary")?.textContent || "",
                Boolean($("chatWorkspaceChoose")?.disabled),
                Boolean($("chatWorkspaceNew")?.hidden),
                Boolean($("chatWorkspaceNew")?.disabled),
                Boolean($("chatWorkspaceReload")?.disabled),
                Boolean(workspacePreview?.hasActive?.())
            ].join("|");
        }
        function composerMenuItem(tag, title, hint, action, disabled = false) {
            const item = node(tag, "", "v3-composer-menu-item");
            if (tag === "button") {
                item.type = "button";
                item.disabled = Boolean(disabled);
            }
            item.setAttribute("role", "menuitem");
            if (action) item.setAttribute("data-composer-action", action);
            const copy = node("span");
            copy.append(node("strong", title));
            if (hint) copy.append(node("small", hint));
            item.append(copy);
            return item;
        }
        function closeMenu(restoreFocus = false) {
            if (!menuOpen) return;
            menuOpen = false;
            lastMenuSignature = "";
            const menu = $("v3ComposerFilesMenu");
            if (menu) menu.hidden = true;
            $("v3ComposerFiles")?.setAttribute("aria-expanded", "false");
            if (restoreFocus) $("v3ComposerFiles")?.focus?.();
        }
        function renderComposerMenu() {
            const menu = $("v3ComposerFilesMenu");
            if (!menu) return;
            const signature = menuSignature();
            if (signature === lastMenuSignature && menu.childNodes.length) return;
            lastMenuSignature = signature;
            const scope = chatScope();
            menu.replaceChildren();
            const ws = workspaceCardMeta();
            const state = ws.state;
            const choose = $("chatWorkspaceChoose"), renew = $("chatWorkspaceNew"), reload = $("chatWorkspaceReload");
            const canPreviewWorkspace = Boolean(workspacePreview?.hasActive?.());
            const head = node("div", "", "v3-composer-menu-head");
            if (scope !== "ordinary") {
                const projectTitle = $("chatCurrentAgent")?.textContent || "";
                head.append(node("strong", scope === "project-client" ? "配对设备项目" : "项目文件"));
                if (projectTitle && projectTitle !== "独立会话") head.append(node("span", projectTitle, "v3-composer-menu-tag"));
                menu.append(head);
                menu.append(
                    composerMenuItem("button", "浏览项目文件", "在右侧工作台查看目录、预览并引用到对话", "project-browse"),
                    composerMenuItem("button", "搜索项目文件", "在工作台搜索文件名或脱敏正文", "project-search")
                );
                if (typeof manageProjectHandler === "function") {
                    menu.append(composerMenuItem("button", "项目设置与管理", "重命名、归档与项目聊天模型配置", "project-manage"));
                } else {
                    const manageHref = $("v3UnifiedProjectFiles")?.getAttribute("href");
                    if (manageHref) {
                        const manage = composerMenuItem("a", "打开项目管理页", "前往完整项目管理与正文搜索", "project-manage");
                        manage.href = manageHref;
                        menu.append(manage);
                    }
                }
                const divider = node("div", "", "v3-composer-menu-head v3-composer-menu-subhead");
                const extraLabels = {
                    editable: ws.deferred ? "可补绑一次" : "未附加",
                    locked: "未附加 · 已固定",
                    unavailable: "资料不可用",
                    unsupported: "仅新会话支持",
                    error: "读取失败",
                    loading: "读取中"
                };
                const tagText = ws.attached && ws.name
                    ? (ws.paused ? `已暂停：${ws.name}` : state === "locked" ? `已固定：${ws.name}` : `已选：${ws.name}`)
                    : (extraLabels[state] || "只读");
                const tag = node("span", tagText, "v3-composer-menu-tag");
                tag.title = tagText;
                if (ws.attached) {
                    tag.dataset.tone = ws.paused ? "paused" : state === "locked" ? "locked" : "active";
                } else if (ws.deferred && state === "editable") {
                    tag.dataset.tone = "active";
                }
                divider.append(node("strong", "项目外额外参考资料"), tag);
                menu.append(divider);
                if (state === "editable" && choose && !choose.disabled) {
                    if (ws.attached) {
                        menu.append(
                            composerMenuItem("button", "查看与预览已选资料", `在工作台查看「${ws.name || "已选资料"}」`, "workspace-open"),
                            composerMenuItem("button", "更换项目外登记目录", "从管理员登记的只读目录重新选择", "workspace-server"),
                            composerMenuItem("button", "从我的电脑重新导入快照", "重新选择本机文件或文件夹并上传", "workspace-computer")
                        );
                        if (canPreviewWorkspace) {
                            menu.append(composerMenuItem("button", "搜索项目外参考文件", "在工作台定位参考资料搜索框", "workspace-search"));
                        }
                        if (typeof clearWorkspaceHandler === "function") {
                            menu.append(composerMenuItem("button", "移除项目外参考资料", "取消附加，仅使用当前项目目录", "workspace-clear"));
                        }
                    } else if (ws.deferred) {
                        menu.append(
                            composerMenuItem("button", "补绑项目外登记目录", "首次补充绑定后即随本会话固定，不可更换", "workspace-server"),
                            composerMenuItem("button", "从我的电脑导入并补绑", "直接选择本机文件或文件夹并上传，绑定后即固定", "workspace-computer")
                        );
                    } else {
                        menu.append(
                            composerMenuItem("button", "选择项目外登记目录", "为当前项目会话叠加管理员登记的只读目录", "workspace-server"),
                            composerMenuItem("button", "从我的电脑导入项目外快照", "直接选择本机文件或文件夹并上传为只读快照", "workspace-computer")
                        );
                    }
                } else if (state === "locked" || state === "unavailable") {
                    if (ws.attached || canPreviewWorkspace) {
                        menu.append(composerMenuItem("button", "查看已固定参考资料", ws.name ? `在工作台浏览「${ws.name}」` : "在右侧工作台查看参考资料状态", "workspace-open"));
                    }
                    if (canPreviewWorkspace) {
                        menu.append(composerMenuItem("button", "搜索项目外参考文件", "在工作台定位已固定的额外参考资料", "workspace-search"));
                    }
                    menu.append(
                        composerMenuItem("button", ws.attached ? "新项目会话换资料" : "新项目会话配置资料",
                            "在当前项目下新建会话以重新配置项目外参考资料", "workspace-new", Boolean(renew?.disabled)),
                        node("p", "项目外额外参考资料随首条消息固定，不允许中途更换。", "v3-composer-menu-note")
                    );
                } else if (state === "unsupported") {
                    menu.append(node("p", "当前历史原生项目会话、已归档项目或设备项目草稿暂不支持附加项目外资料；在活动本地项目新建会话即可配置。", "v3-composer-menu-note"));
                } else {
                    menu.append(composerMenuItem("button", "重新读取额外参考资料", "从服务端核对项目外参考资料状态", "workspace-reload", Boolean(reload?.disabled)));
                }
                return;
            }
            const stateLabels = {
                editable: "首条消息前可配置",
                locked: "已固定",
                unavailable: "不可用",
                error: "读取失败",
                loading: "读取中"
            };
            head.append(node("strong", "本会话参考资料"), node("span", stateLabels[state] || "只读", "v3-composer-menu-tag"));
            menu.append(head);
            if (state === "editable" && choose && !choose.disabled) {
                menu.append(
                    composerMenuItem("button", "选择服务器登记目录", "从管理员配置的只读目录中选择", "workspace-server"),
                    composerMenuItem("button", "从我的电脑导入快照", "勾选本机文件并上传为只读快照", "workspace-computer"),
                    composerMenuItem("button", canPreviewWorkspace ? "浏览参考文件与资料状态" : "在工作台查看资料状态",
                        canPreviewWorkspace ? "打开右侧「文件与资料」查看文件列表与脱敏预览" : "打开右侧「文件与资料」标签页", "open-files")
                );
                if (canPreviewWorkspace) {
                    menu.append(composerMenuItem("button", "搜索参考文件", "打开工作台并定位参考文件搜索框", "workspace-search"));
                }
                return;
            }
            if (state === "locked" || state === "unavailable") {
                const summary = $("chatWorkspaceSummary")?.textContent || "查看当前已固定的参考资料";
                menu.append(
                    composerMenuItem("button", canPreviewWorkspace ? "浏览参考文件与资料状态" : "在工作台查看资料状态", summary, "open-files")
                );
                if (canPreviewWorkspace) {
                    menu.append(composerMenuItem("button", "搜索参考文件", "打开工作台并定位参考文件搜索框", "workspace-search"));
                }
                menu.append(
                    composerMenuItem("button", "新会话换目录", "新建普通会话以重新选择参考资料", "workspace-new", Boolean(renew?.disabled))
                );
                menu.append(node("p", "普通会话发送首条消息后参考资料即固定，不允许中途更换。", "v3-composer-menu-note"));
                return;
            }
            menu.append(
                composerMenuItem("button", "在工作台查看资料状态", "打开右侧「文件与资料」标签页", "open-files"),
                composerMenuItem("button", "重新读取资料状态", "从服务端核对当前参考目录状态", "workspace-reload", Boolean(reload?.disabled))
            );
        }
        function openMenu() {
            const menu = $("v3ComposerFilesMenu");
            if (!menu) {
                openView("files", true, true);
                sync();
                return;
            }
            renderComposerMenu();
            menuOpen = true;
            menu.hidden = false;
            $("v3ComposerFiles")?.setAttribute("aria-expanded", "true");
            const first = [...menu.querySelectorAll('[role="menuitem"]')].find(item => !item.disabled);
            first?.focus?.();
        }
        function handleMenuKey(event) {
            const menu = $("v3ComposerFilesMenu");
            if (!menuOpen || !menu) return;
            if (event.key === "Escape") {
                event.preventDefault();
                closeMenu(true);
                return;
            }
            if (event.key === "Tab") {
                closeMenu(false);
                return;
            }
            const items = [...menu.querySelectorAll('[role="menuitem"]')].filter(item => !item.disabled);
            if (!items.length) return;
            const index = items.indexOf(event.target);
            const positions = {
                ArrowDown: index < 0 || index === items.length - 1 ? 0 : index + 1,
                ArrowUp: index <= 0 ? items.length - 1 : index - 1,
                Home: 0,
                End: items.length - 1
            };
            if (!Object.hasOwn(positions, event.key)) return;
            event.preventDefault();
            items[positions[event.key]]?.focus?.();
        }
        function icon(name, className = "") {
            const namespace = "http://www.w3.org/2000/svg";
            const svg = document.createElementNS?.(namespace, "svg") || node("svg");
            svg.setAttribute("class", className);
            svg.setAttribute("aria-hidden", "true");
            svg.setAttribute("focusable", "false");
            const paths = {
                search: "M15.5 15.5 21 21M17 10a7 7 0 1 1-14 0 7 7 0 0 1 14 0Z",
                close: "m6 6 12 12M6 18 18 6",
                folder: "M3 7V5h7l2 3h9v12H3Z",
                right: "m9 6 6 6-6 6"
            };
            if (Object.hasOwn(paths, name)) {
                const path = document.createElementNS?.(namespace, "path") || node("path");
                svg.setAttribute("viewBox", "0 0 24 24");
                path.setAttribute("d", paths[name]);
                svg.append(path);
            } else {
                svg.setAttribute("viewBox", "0 0 24 24");
                const use = document.createElementNS?.(namespace, "use") || node("use");
                use.setAttribute("href", `/console/v2/assets/workbench-icons.svg?v=1.0.0#${name}`);
                svg.append(use);
            }
            return svg;
        }
        function updateTabLabel(tab) {
            const {title, icon: glyph} = views[tab.view];
            tab.button.replaceChildren(icon(glyph), node("span", title));
            tab.close.setAttribute("aria-label", `关闭${title}`);
            tab.close.title = `关闭${title}`;
        }
        function addTab(view) {
            const id = ++nextTabId;
            const wrapper = node("div", "", "v3-workbench-tab");
            wrapper.setAttribute("role", "presentation");
            const button = node("button"), close = node("button", "", "v3-workbench-tab-close");
            button.id = `v3WorkbenchTab${id}`;
            button.type = close.type = "button";
            button.setAttribute("role", "tab");
            button.setAttribute("aria-controls", "v3ContextBody");
            button.setAttribute("aria-keyshortcuts", "Delete");
            button.setAttribute("data-workbench-tab", String(id));
            close.setAttribute("data-workbench-close", String(id));
            close.append(icon("close"));
            const tab = {id, view, wrapper, button, close, query: ""};
            updateTabLabel(tab);
            openTabs.push(tab);
            wrapper.append(button, close);
            tabs.append(wrapper);
            return tab;
        }
        function selectTab(tab) {
            if (selectedTab === tab) return;
            selectedTab = tab;
            for (const entry of openTabs) {
                const selected = entry === tab;
                entry.button.setAttribute("aria-selected", String(selected));
                entry.button.tabIndex = selected ? 0 : -1;
                entry.wrapper.classList.toggle("is-active", selected);
            }
            $("v3ContextBody").setAttribute("aria-labelledby", tab.button.id);
            if (tab.view === "home" && searchInput) searchInput.value = tab.query;
            updateSearch();
        }
        function openView(view, open = false, focus = false) {
            let tab = openTabs.find(entry => entry.view === view);
            if (!tab && selectedTab?.view === "home") {
                tab = selectedTab;
                tab.view = view;
                tab.query = "";
                updateTabLabel(tab);
            }
            selectTab(tab || addTab(view));
            if (open) host.CmAgentV3?.openContext?.();
            if (focus) selectedTab.button.focus();
        }
        function removeTab(tab) {
            const index = openTabs.indexOf(tab);
            if (index === -1) return;
            openTabs.splice(index, 1);
            tab.wrapper.remove();
            if (selectedTab === tab) selectTab(openTabs[Math.min(index, openTabs.length - 1)] || addTab("home"));
            sync();
            selectedTab.button.focus();
        }
        function handleTabKey(event) {
            const tab = openTabs.find(entry => entry.button === event.target);
            if (!tab) return;
            const index = openTabs.indexOf(tab), last = openTabs.length - 1;
            if (event.key === "Delete") {
                event.preventDefault();
                removeTab(tab);
                return;
            }
            const positions = {ArrowLeft: index === 0 ? last : index - 1, ArrowRight: index === last ? 0 : index + 1, Home: 0, End: last};
            if (!Object.hasOwn(positions, event.key)) return;
            event.preventDefault();
            selectTab(openTabs[positions[event.key]]);
            sync();
            selectedTab.button.focus();
        }
        function resource(tag, title, hint, glyph, className = "v3-workbench-resource") {
            const entry = node(tag, "", className);
            if (tag === "button") entry.type = "button";
            const label = node("span");
            label.append(node("strong", title));
            if (hint) label.append(node("small", hint));
            entry.append(icon(glyph, "v3-workbench-resource-icon"), label, icon("right", "v3-workbench-arrow"));
            return entry;
        }
        function viewButton(view, className) {
            const {title, hint, icon: glyph} = views[view];
            const button = resource("button", title, hint, glyph, className);
            button.setAttribute("data-workbench-view", view);
            return button;
        }
        function projectSearchHref() {
            const context = $("v3UnifiedProjectContext");
            const href = context && !context.hidden ? $("v3UnifiedProjectFiles")?.getAttribute("href")
                : isProject() && projectReady() ? "/console/v3/projects.html" : "";
            if (!href) return "";
            // 使用业务层生成的同源项目入口，搜索关键词留在用户当前页面。
            return href + (href.includes("clientProjectId=") ? "#clientProjectSearchForm" : "#projectSearchForm");
        }
        function updateSearch() {
            if (!searchResults || !selectedTab || selectedTab.view !== "home") return;
            const query = selectedTab.query.trim();
            searchResults.replaceChildren();
            hide(searchResults, !query);
            if (!query) return;

            if (/^(?:[a-z][a-z\d+.-]*:\/\/|https?:|javascript:|data:|file:)/i.test(query)) {
                let url;
                try { url = new URL(query); }
                catch { /* 无法解析时在搜索框下给出同一条格式提示。 */ }
                if (url && /^https?:\/\//i.test(query) && !url.username && !url.password) {
                    const entry = resource("a", "在新窗口打开", url.host, "overview");
                    entry.href = url.href;
                    entry.target = "_blank";
                    entry.rel = "noopener noreferrer";
                    searchResults.append(entry);
                } else searchResults.append(node("p", "请输入完整的 HTTP 或 HTTPS 网址。"));
                return;
            }

            const normalized = query.toLowerCase();
            for (const [view, {title, hint}] of Object.entries(views)) {
                if (view !== "home" && (title + hint).toLowerCase().includes(normalized)) searchResults.append(viewButton(view));
            }
            if (filePreview && chatScope() !== "ordinary") {
                const inPlace = resource("button", "在当前项目文件中搜索", `搜索“${query}”并留在当前会话`, "skills");
                inPlace.setAttribute("data-workbench-project-search", query);
                searchResults.append(inPlace);
            }
            if (workspacePreview?.hasActive?.()) {
                const inWorkspace = resource("button", "在当前参考资料中搜索", `搜索“${query}”并留在当前会话`, "folder");
                inWorkspace.setAttribute("data-workbench-workspace-search", query);
                searchResults.append(inWorkspace);
            }
            if (!unified() && projectFiles) {
                const entry = resource("a", "前往项目管理页搜索", "在项目管理页浏览目录或搜索正文", "skills");
                entry.href = projectFiles;
                searchResults.append(entry);
            }
            if (!searchResults.firstChild) searchResults.append(node("p", "没有匹配的入口。可尝试文件、权限、审批或运行。"));
        }
        function makeHome() {
            const home = groups.home, search = node("form", "", "v3-workbench-search");
            search.setAttribute("role", "search");
            search.setAttribute("aria-label", "工作台搜索");
            searchInput = node("input");
            searchInput.type = "search";
            searchInput.autocomplete = "off";
            searchInput.spellcheck = false;
            searchInput.maxLength = 2048;
            searchInput.placeholder = "搜索入口或输入网址";
            searchInput.setAttribute("aria-label", searchInput.placeholder);
            search.append(icon("search"), searchInput);
            searchResults = node("div", "", "v3-workbench-search-results");
            searchResults.setAttribute("aria-live", "polite");
            const quick = node("section", "", "v3-workbench-home-section");
            const grid = node("div", "", "v3-workbench-grid");
            for (const view of ["settings", "files", "approvals", "runs"]) grid.append(viewButton(view, "v3-workbench-tile"));
            quick.append(node("h3", "快速打开"), grid);
            const recent = node("section", "", "v3-workbench-home-section");
            const links = node("div", "", "v3-workbench-resources");
            projectResource = resource("button", "当前项目文件", "在工作台浏览目录、搜索正文与预览文件", "skills");
            projectResource.setAttribute("data-workbench-view", "files");
            projectResource.setAttribute("data-workbench-project-files", "true");
            projectManageResource = resource("button", "当前项目设置", "重命名、归档与项目聊天模型配置", "agents");
            projectManageResource.setAttribute("data-workbench-project-manage", "true");
            const runs = resource("a", "全部运行记录", "查看完整输出、受控操作与错误编号", "runs");
            runs.href = "/console/v3/runs.html";
            links.append(projectResource, projectManageResource, runs);
            recent.append(node("h3", "常用资源"), links);
            home.append(search, searchResults, quick, recent);
            listen(searchInput, "input", () => {
                selectedTab.query = searchInput.value;
                updateSearch();
            });
            listen(search, "submit", event => {
                event.preventDefault();
                const result = searchResults.querySelector("button, a[href]");
                // 回车可打开工作台标签。链接先获得焦点，避免搜索时离开当前会话。
                if (result?.tagName === "A") result.focus();
                else result?.click();
            });
        }
        function projectReady() { return Boolean($("projectDevelopment") && !$("projectDevelopment").hidden); }
        function projectBodyReady() { return projectReady() && Boolean($("projectChatBody") && !$("projectChatBody").hidden); }
        function hasPending(project) {
            if (project) return Boolean(projectBodyReady() && $("projectApprovalItems")?.querySelector("button"));
            return Boolean($("chatApprovalRegion") && !$("chatApprovalRegion").hidden);
        }
        function sync() {
            if (!active || !groups || !selectedTab) return;
            const project = isProject(), ready = projectBodyReady();
            const scope = chatScope(), inProjectScope = scope !== "ordinary";
            // 原模块控制业务节点的 hidden；适配层只镜像到自己拥有的布局包装层。
            // 项目树始终提供切换入口；选择项目后业务模块再切入项目聊天。
            hide($("v3ProjectSelectorNavigation"), !project && !$("v3ProjectSelectorNavigation")?.querySelector(".v3-project-tree"));
            hide($("v3ProjectConversationNavigation"), !project || !projectReady());
            const pending = hasPending(project), newlyPending = pending && !pendingBefore;
            const focusApprovalTab = newlyPending && $("v3ContextPanel")?.contains(document.activeElement);
            pendingBefore = pending;
            if (newlyPending) openView("approvals");

            const view = selectedTab.view;
            hide(groups.home, view !== "home");
            hide(groups.settings, view !== "settings");
            hide(groups.files, view !== "files");
            hide(groups.approvals, view !== "approvals");
            hide(groups.ordinaryApprovals, project);
            hide(groups.projectApprovals, !project || !ready);
            hide(groups.runs, view !== "runs");
            hide($("v3ProjectOperationsContext"), !project || !ready);
            const ws = workspaceCardMeta();
            if (scope !== lastScope) {
                setFilesTab("project");
            }
            const activeProject = $("v3UnifiedProjectContext");
            const client = $("v3OrdinaryClientContext");
            const hasSettings = client && !client.hidden;
            hide(groups.settingsHint, !project && Boolean(hasSettings));
            const hasProjectAccess = Boolean(activeProject && !activeProject.hidden) || (unified() && inProjectScope);
            const showProjectSubtabs = inProjectScope && hasProjectAccess;
            // 项目会话通过顶部分段标签在「项目文件」与「项目外参考」间切换，避免双文件浏览器纵向堆叠造成嵌套滚动。
            hide(groups.legacyFiles, unified() || !project);
            hide(groups.filesSubtabs, !showProjectSubtabs);
            hide(groups.projectFileAccess, !hasProjectAccess || (showProjectSubtabs && activeFilesTab !== "project"));
            hide(groups.referenceFiles, showProjectSubtabs && activeFilesTab !== "reference");
            hide(groups.referenceHeading, true);
            hide(groups.extraRefDock, !showProjectSubtabs || activeFilesTab !== "project");
            hide(groups.settingsControls, project);
            if (groups.filesTabReferenceBadge) {
                const badgeText = ws.attached
                    ? (ws.paused ? "已暂停" : ws.state === "locked" ? "已固定" : "已选")
                    : ws.deferred && ws.state === "editable" ? "可补绑"
                        : ws.state === "error" || ws.state === "unavailable" ? "不可用"
                            : ws.state === "unsupported" ? "不支持"
                                : ws.state === "loading" ? "读取中" : "未附加";
                const badgeTone = ws.attached
                    ? (ws.paused ? "paused" : ws.state === "locked" ? "locked" : "active")
                    : ws.deferred && ws.state === "editable" ? "active"
                        : ws.state === "error" || ws.state === "unavailable" ? "error" : "neutral";
                if (groups.filesTabReferenceBadge.textContent !== badgeText) groups.filesTabReferenceBadge.textContent = badgeText;
                groups.filesTabReferenceBadge.dataset.tone = badgeTone;
            }
            if (showProjectSubtabs && groups.extraRefDockText && groups.extraRefDockAction) {
                const renew = $("chatWorkspaceNew");
                const name = ws.name || "已选参考资料";
                let dockText = ws.deferred && ws.state === "editable"
                    ? "项目外参考：未附加（会话中途可补绑一次）"
                    : "项目外参考：未附加（首条消息前可配置）";
                let dockActionLabel = ws.deferred && ws.state === "editable" ? "去补绑" : "去配置";
                let dockAction = "reference";
                let dockDisabled = false;
                if (ws.attached) {
                    dockText = ws.paused ? `项目外参考：${name}（配对设备暂停）`
                        : ws.state === "locked" ? `项目外参考：${name}（已固定）` : `项目外参考：${name}`;
                    dockActionLabel = "查看";
                } else if (ws.state === "locked") {
                    dockText = "项目外参考：未附加（已随首条消息固定）";
                    dockActionLabel = "新会话配置";
                    dockAction = "new";
                    dockDisabled = Boolean(!renew || renew.hidden || renew.disabled);
                } else if (ws.state === "unavailable") {
                    dockText = "项目外参考：原资料已失效";
                    dockActionLabel = "查看处理";
                } else if (ws.state === "unsupported") {
                    dockText = "项目外参考：当前会话暂不支持";
                    dockActionLabel = "查看说明";
                } else if (ws.state === "error" || ws.state === "loading") {
                    dockText = ws.state === "error" ? "项目外参考：读取失败" : "项目外参考：正在读取…";
                    dockActionLabel = "查看";
                }
                if (groups.extraRefDockText.textContent !== dockText) groups.extraRefDockText.textContent = dockText;
                groups.extraRefDockText.title = dockText;
                if (groups.extraRefDockAction.textContent !== dockActionLabel) groups.extraRefDockAction.textContent = dockActionLabel;
                groups.extraRefDockAction.dataset.dockAction = dockAction;
                groups.extraRefDockAction.disabled = dockDisabled;
                groups.extraRefDock.dataset.tone = ws.attached
                    ? (ws.paused ? "paused" : ws.state === "locked" ? "locked" : "active")
                    : ws.deferred && ws.state === "editable" ? "active"
                        : ws.state === "error" || ws.state === "unavailable" ? "error" : "neutral";
            }
            const panelOpen = !$("v3ContextPanel")?.hidden;
            filePreview?.setVisible(view === "files" && hasProjectAccess && (!showProjectSubtabs || activeFilesTab === "project") && panelOpen);
            workspacePreview?.setVisible(view === "files" && (!showProjectSubtabs || activeFilesTab === "reference") && panelOpen);
            hide(groups.approvalEmpty, project ? pending || ready
                : pending || ($("chatApprovalHistoryRegion") && !$("chatApprovalHistoryRegion").hidden));
            const fileHref = projectSearchHref();
            hide(projectResource, !inProjectScope && !fileHref);
            hide(projectManageResource, !inProjectScope || typeof manageProjectHandler !== "function");
            hide(groups.projectOperations, !inProjectScope);
            if (fileHref !== projectFiles || scope !== lastScope) {
                projectFiles = fileHref;
                if (scope !== lastScope) {
                    lastScope = scope;
                    closeMenu(false);
                }
                updateSearch();
            }
            const composer = $("v3ComposerFiles");
            if (composer) {
                const composerLabel = inProjectScope
                    ? (ws.attached && ws.name ? `项目文件与资料（已附加：${ws.name}）` : "项目文件与资料")
                    : "打开文件与参考资料";
                if (composer.getAttribute("aria-label") !== composerLabel) {
                    composer.setAttribute("aria-label", composerLabel);
                    composer.title = composerLabel;
                }
                composer.dataset.hasExtraRef = String(inProjectScope && ws.attached);
                composer.dataset.extraRefTone = inProjectScope && ws.attached
                    ? (ws.paused ? "paused" : ws.state === "locked" ? "locked" : "active") : "";
            }
            if (menuOpen) renderComposerMenu();

            hide(ordinaryNotice, project || !pending);
            hide(projectNotice, !project || !pending);
            const toggle = $("v3ContextToggle");
            const label = pending ? "工作台，存在待审批操作" : "工作台";
            if (toggle && toggle.getAttribute("aria-label") !== label) toggle.setAttribute("aria-label", label);
            if (newlyPending) {
                host.CmAgentV3?.openContext?.();
                if (focusApprovalTab) selectedTab.button.focus();
            }
        }
        function makeNotice(parent) {
            if (!parent) return null;
            const notice = node("button", "有待审批操作，打开工作台核对", "v3-approval-notice");
            notice.type = "button";
            notice.hidden = true;
            notice.dataset.v3ApprovalNotice = "";
            parent.insertBefore(notice, parent.firstChild);
            created.push(notice);
            return notice;
        }
        function makeContext() {
            tabs = $("v3ContextTabs");
            const body = $("v3ContextBody");
            if (!tabs || !body) return;
            groups = {
                home: section("v3WorkbenchHome"),
                settings: section("v3OrdinarySettings", unified() ? "下一轮设置" : "本轮资料与本机授权"),
                files: section("v3WorkbenchFiles", "文件与资料"),
                approvals: section("v3WorkbenchApprovals", "变更与审批"),
                runs: section("v3ChatRuns", "运行记录")
            };
            groups.ordinaryApprovals = node("div");
            groups.ordinaryApprovals.id = "v3OrdinaryApprovals";
            groups.projectApprovals = node("div");
            groups.projectApprovals.id = "v3ProjectApprovals";
            groups.approvalEmpty = node("p", "当前会话暂无待审批操作。", "field-help");
            groups.approvals.append(groups.approvalEmpty, groups.ordinaryApprovals, groups.projectApprovals);
            groups.legacyFiles = node("div");
            const projectLink = node("a", "打开项目文件与搜索", "button ghost");
            projectLink.href = "/console/v3/chat.html";
            groups.legacyFiles.append(projectLink);
            groups.filesSubtabs = node("div", "", "v3-files-subtabs");
            groups.filesSubtabs.id = "v3FilesSubtabs";
            groups.filesSubtabs.setAttribute("role", "tablist");
            groups.filesSubtabs.setAttribute("aria-label", "文件与资料分组");
            groups.filesSubtabs.hidden = true;
            groups.filesTabProject = node("button", "", "v3-files-subtab is-active");
            groups.filesTabProject.type = "button";
            groups.filesTabProject.setAttribute("role", "tab");
            groups.filesTabProject.setAttribute("aria-selected", "true");
            groups.filesTabProject.setAttribute("data-files-tab", "project");
            groups.filesTabProject.tabIndex = 0;
            groups.filesTabProject.append(node("span", "项目文件"));
            groups.filesTabReference = node("button", "", "v3-files-subtab");
            groups.filesTabReference.type = "button";
            groups.filesTabReference.setAttribute("role", "tab");
            groups.filesTabReference.setAttribute("aria-selected", "false");
            groups.filesTabReference.setAttribute("data-files-tab", "reference");
            groups.filesTabReference.tabIndex = -1;
            groups.filesTabReferenceBadge = node("span", "未附加", "v3-files-subtab-badge");
            groups.filesTabReference.append(node("span", "项目外参考"), groups.filesTabReferenceBadge);
            groups.filesSubtabs.append(groups.filesTabProject, groups.filesTabReference);
            groups.projectFileAccess = node("div", "", "v3-workbench-project-files");
            groups.projectFileAccess.setAttribute("data-files-slot", "project");
            groups.referenceFiles = node("div", "", "v3-workbench-reference-files");
            groups.referenceFiles.setAttribute("data-files-slot", "reference");
            groups.referenceHeading = node("div", "", "v3-workbench-slot-heading");
            groups.referenceHeading.hidden = true;
            groups.referenceHeading.append(node("h4", "项目外额外参考资料"), node("span", "只读注入"));
            groups.referenceFiles.append(groups.referenceHeading);
            groups.extraRefDock = node("div", "", "v3-extra-ref-dock");
            groups.extraRefDock.id = "v3ExtraRefDock";
            groups.extraRefDock.hidden = true;
            groups.extraRefDockText = node("span", "项目外参考：未附加", "v3-extra-ref-dock-text");
            groups.extraRefDockAction = node("button", "去配置", "button ghost compact v3-extra-ref-dock-btn");
            groups.extraRefDockAction.type = "button";
            groups.extraRefDockAction.setAttribute("data-dock-action", "reference");
            groups.extraRefDock.append(groups.extraRefDockText, groups.extraRefDockAction);
            groups.files.append(groups.legacyFiles, groups.filesSubtabs, groups.projectFileAccess, groups.referenceFiles, groups.extraRefDock);
            groups.settingsControls = node("div", "", "v3-workbench-settings-controls");
            groups.settingsHint = node("p", "执行来源与授权由当前项目会话决定。", "field-help");
            groups.settings.append(groups.settingsControls, groups.settingsHint);
            groups.projectOperations = node("div", "", "v3-workbench-project-operations");
            groups.projectOperations.id = "v3WorkbenchProjectOperations";
            groups.projectOperations.hidden = true;
            const runLink = node("a", "查看完整运行记录", "button ghost");
            runLink.href = "/console/v3/runs.html";
            groups.runsLink = runLink;
            groups.runs.append(node("p", "在会话中核对当前运行、项目受控操作和停止请求。完整输出、工具调用与错误编号见运行记录。", "field-help"),
                groups.projectOperations, runLink);
            makeHome();
            selectTab(addTab("home"));

            listen(groups.filesSubtabs, "click", event => {
                const target = event.target?.closest?.("[data-files-tab]");
                if (!target) return;
                setFilesTab(target.getAttribute("data-files-tab"), false);
                sync();
            });
            listen(groups.filesSubtabs, "keydown", event => {
                const target = event.target?.closest?.("[data-files-tab]");
                if (!target) return;
                if (!["ArrowLeft", "ArrowRight", "Home", "End"].includes(event.key)) return;
                event.preventDefault();
                const next = event.key === "Home" ? "project"
                    : event.key === "End" ? "reference"
                        : activeFilesTab === "project" ? "reference" : "project";
                setFilesTab(next, true);
                sync();
            });
            listen(groups.extraRefDockAction, "click", () => {
                if (groups.extraRefDockAction.dataset.dockAction === "new") {
                    $("chatWorkspaceNew")?.click();
                    return;
                }
                setFilesTab("reference", true);
                sync();
            });
            listen(tabs, "click", event => {
                const close = event.target?.closest?.("[data-workbench-close]");
                const button = event.target?.closest?.("[data-workbench-tab]");
                const tab = openTabs.find(entry => entry.id === Number(close?.dataset.workbenchClose || button?.dataset.workbenchTab));
                if (!tab) return;
                if (close) removeTab(tab);
                else { selectTab(tab); sync(); tab.button.focus(); }
            });
            listen(tabs, "keydown", handleTabKey);
            listen($("v3ComposerFiles"), "click", () => {
                if (menuOpen) closeMenu(false);
                else openMenu();
            });
            listen($("v3ComposerFilesMenu"), "click", event => {
                const item = event.target?.closest?.("[data-composer-action]");
                if (!item || item.disabled) return;
                const action = item.getAttribute("data-composer-action");
                closeMenu(false);
                if (action === "project-browse") {
                    setFilesTab("project");
                    openView("files", true, true);
                    sync();
                } else if (action === "open-files") {
                    openView("files", true, true);
                    sync();
                } else if (action === "project-search") {
                    openProjectSearch("");
                } else if (action === "project-manage") {
                    manageProjectHandler?.();
                } else if (action === "workspace-open") {
                    openReferenceFiles(true);
                } else if (action === "workspace-search") {
                    openWorkspaceSearch("");
                } else if (action === "workspace-server") {
                    openWorkspaceDialog("server");
                } else if (action === "workspace-computer") {
                    openWorkspaceDialog("computer");
                } else if (action === "workspace-clear") {
                    clearWorkspaceHandler?.();
                } else if (action === "workspace-new") {
                    $("chatWorkspaceNew")?.click();
                } else if (action === "workspace-reload") {
                    $("chatWorkspaceReload")?.click();
                    openReferenceFiles(true);
                }
            });
            listen($("v3ComposerFilesMenu"), "keydown", handleMenuKey);
            listen(document, "click", event => {
                if (!menuOpen) return;
                const menu = $("v3ComposerFilesMenu"), button = $("v3ComposerFiles");
                if (menu?.contains(event.target) || button?.contains(event.target)) return;
                closeMenu(false);
            });
            listen(document, "keydown", event => {
                if (!menuOpen || event.key !== "Escape") return;
                // workspace.js 在挂载前已于 document 冒泡阶段监听 Escape，必须在捕获阶段拦截并阻断传播，避免连带关闭右侧工作台。
                event.preventDefault();
                event.stopPropagation?.();
                closeMenu(true);
            }, true);
            listen($("v3WorkbenchNewTab"), "click", () => {
                selectTab(addTab("home"));
                sync();
                $("v3ContextBody").scrollTop = 0;
                searchInput.focus();
                selectedTab.wrapper.scrollIntoView?.({block: "nearest", inline: "nearest"});
            });
            listen($("v3WorkbenchExpand"), "click", event => {
                const expanded = document.body.classList.toggle("v3-context-wide");
                event.currentTarget.setAttribute("aria-pressed", String(expanded));
            });
            listen(body, "click", event => {
                const projectSearch = event.target?.closest?.("[data-workbench-project-search]");
                if (projectSearch) {
                    openProjectSearch(projectSearch.getAttribute("data-workbench-project-search") || "");
                    return;
                }
                const projectManage = event.target?.closest?.("[data-workbench-project-manage]");
                if (projectManage) {
                    manageProjectHandler?.();
                    return;
                }
                const workspaceSearch = event.target?.closest?.("[data-workbench-workspace-search]");
                if (workspaceSearch) {
                    openWorkspaceSearch(workspaceSearch.getAttribute("data-workbench-workspace-search") || "");
                    return;
                }
                const viewTrigger = event.target?.closest?.("[data-workbench-view]");
                const view = viewTrigger?.dataset.workbenchView;
                if (view && Object.hasOwn(views, view)) {
                    if (view === "files" && viewTrigger?.hasAttribute?.("data-workbench-project-files")) {
                        setFilesTab("project");
                    }
                    openView(view, false, true);
                    sync();
                    body.scrollTop = 0;
                }
            });
        }
        function restoreProject() {
            restore(projectBorrowed);
            if (projectNotice) {
                const index = created.indexOf(projectNotice);
                if (index >= 0) created.splice(index, 1);
                projectNotice.remove();
                projectNotice = null;
            }
            pendingBefore = false;
        }
        const layoutHooks = {
            beforeProjectReplace() { restoreProject(); },
            afterProjectClone() {
                if (!active || !groups) return;
                borrow($("v3ProjectConversationNavigation"), $("v3WorkspaceNavigation"), projectBorrowed);
                borrow($("v3ProjectApprovalContext"), groups.projectApprovals, projectBorrowed);
                borrow($("v3ProjectOperationsContext"), groups.runs, projectBorrowed);
                projectNotice = makeNotice($("projectChatBody"));
                sync();
            },
            beforeDispose() { restoreProject(); }
        };
        return {
            layoutHooks,
            setFilesProject(project, access) {
                filePreview?.setProject(project, access);
                sync();
            },
            setWorkspaceFiles(target, access) {
                workspacePreview?.setProject(target, access);
                updateSearch();
                sync();
            },
            openReferenceFiles(focus = false) {
                openReferenceFiles(focus);
            },
            setReferenceHandler(handler) {
                referenceHandler = typeof handler === "function" ? handler : null;
            },
            setManageProjectHandler(handler) {
                manageProjectHandler = typeof handler === "function" ? handler : null;
                sync();
            },
            setClearWorkspaceHandler(handler) {
                clearWorkspaceHandler = typeof handler === "function" ? handler : null;
                sync();
            },
            getProjectOperationsContainer() {
                return groups?.projectOperations || null;
            },
            setRunsLinkHref(href) {
                if (groups?.runsLink) groups.runsLink.href = href || "/console/v3/runs.html";
            },
            mount() {
                if (active || document?.body?.dataset.consoleVersion !== "v3" || document.body.dataset.page !== "chatPage"
                        || !$("v3WorkspaceNavigation") || !$("v3ContextBody") || !$("v3ContextTabs")) return;
                active = true;
                makeContext();
                if (!unified()) {
                    borrow($("v3ProjectSelectorNavigation"), $("v3WorkspaceNavigation"));
                    borrow($("chatModeSwitch"), $("v3WorkspaceNavigation"));
                    borrow($("chatSessionPanel"), $("v3WorkspaceNavigation"));
                }
                if (groups) {
                    borrow($("v3OrdinaryClientContext"), groups.settingsControls);
                    borrow($("v3OrdinaryWorkspaceContext"), groups.referenceFiles);
                    borrow($("v3UnifiedProjectFiles"), groups.projectFileAccess);
                    borrow($("chatApprovalRegion"), groups.ordinaryApprovals);
                    borrow($("chatApprovalHistoryRegion"), groups.ordinaryApprovals);
                }
                if (groups && unified()) {
                    filePreview = host.CmAgentV3ProjectFiles?.createPanel({
                        document,
                        host,
                        container: groups.projectFileAccess,
                        managementLink: $("v3UnifiedProjectFiles"),
                        onReferenceFile: path => referenceHandler?.(path)
                    });
                    workspacePreview = host.CmAgentV3ProjectFiles?.createPanel({
                        document, host, container: groups.referenceFiles, variant: "workspace"
                    });
                }
                ordinaryNotice = makeNotice($("ordinaryChatMain"));
                // 使用页面级委托，项目切换移除提示后不在监听列表中继续持有旧模板节点。
                listen($("chatPage"), "click", event => {
                    if (event.target?.closest?.("[data-v3-approval-notice]")) {
                        openView("approvals", true, true);
                        sync();
                    }
                });
                listen($("chatSessionsToggle"), "click", () => host.CmAgentV3?.openNavigation?.());
                listen($("v3NewConversation"), "click", event => {
                    if (unified()) return;
                    event.preventDefault();
                    const project = isProject();
                    const device = project && $("clientProjectChatMount") && !$("clientProjectChatMount").hidden;
                    const action = $(device ? "clientProjectNewConversation" : project ? "projectNewConversation" : "newChatConversationBtn");
                    if (!action || action.disabled || action.hidden) {
                        if (project) {
                            const navigation = $("v3ProjectSelectorNavigation");
                            const target = navigation?.querySelector(".v3-project-row[aria-expanded='true'], .v3-project-row")
                                || navigation?.querySelector(".v3-project-add") || $("chatProjectSelect");
                            target?.focus();
                        } else $("chatAgentSelect")?.focus();
                        return;
                    }
                    action.click();
                    host.CmAgentV3?.closeNavigation?.();
                });
                listen($("v3FindConversation"), "click", event => {
                    if (unified()) return;
                    event.preventDefault();
                    host.CmAgentV3?.openNavigation?.();
                    const projectSearch = isProject() ? $("v3ProjectConversationSearch") : null;
                    if (projectSearch) {
                        projectSearch.hidden = false;
                        projectSearch.focus();
                    } else {
                        $(isProject() ? "chatProjectSelect" : "chatConversationSearch")?.focus();
                    }
                });
                listen($("v3WorkspaceNavigation"), "click", event => {
                    if (unified()) return;
                    if (event.target?.closest?.("#chatConversationList button, #projectConversationList button")) host.CmAgentV3?.closeNavigation?.();
                });
                // 观察真实模块更新的可见性、作用域与审批节点；不参与请求，也不依据正文推断审批结果。
                if (host.MutationObserver) {
                    observer = new host.MutationObserver(sync);
                    observer.observe(document.body, {
                        subtree: true, childList: true, attributes: true,
                        attributeFilter: [
                            "hidden", "data-chat-scope", "data-workspace-state",
                            "data-workspace-mode", "data-workspace-name", "data-workspace-paused"
                        ]
                    });
                    const projectLink = $("v3UnifiedProjectFiles");
                    if (projectLink) observer.observe(projectLink, {attributes: true, attributeFilter: ["href"]});
                    const renewBtn = $("chatWorkspaceNew");
                    if (renewBtn) observer.observe(renewBtn, {attributes: true, attributeFilter: ["disabled", "hidden"]});
                }
                if ($("v3ProjectConversationNavigation")) layoutHooks.afterProjectClone();
                sync();
            },
            dispose() {
                if (!active) return;
                active = false;
                closeMenu(false);
                observer?.disconnect(); observer = null;
                listeners.splice(0).forEach(remove => remove());
                filePreview?.dispose();
                filePreview = null;
                workspacePreview?.dispose();
                workspacePreview = null;
                restoreProject();
                restore(borrowed);
                created.splice(0).forEach(value => value.remove());
                openTabs.splice(0).forEach(tab => tab.wrapper.remove());
                $("v3ComposerFilesMenu")?.replaceChildren();
                delete document.body.dataset.chatScope;
                document.body.classList.remove("v3-context-wide");
                $("v3WorkbenchExpand")?.setAttribute("aria-pressed", "false");
                $("v3ContextBody")?.removeAttribute("aria-labelledby");
                groups = tabs = searchInput = searchResults = projectResource = projectManageResource = null;
                projectFiles = ordinaryNotice = selectedTab = null;
                clearWorkspaceHandler = null;
                activeFilesTab = "project";
                nextTabId = 0;
                pendingBefore = false;
                lastScope = "";
                lastMenuSignature = "";
            }
        };
    }
    return {createWorkspaceAdapter};
});
