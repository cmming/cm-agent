(function (root, factory) {
    const exported = factory();
    if (typeof module === "object" && module.exports) module.exports = exported;
    else root.CmAgentV3Chat = exported.createWorkspaceAdapter({document: root.document, host: root});
})(typeof globalThis === "object" ? globalThis : this, function () {
    "use strict";

    const views = {
        home: {title: "新标签页", icon: "overview"},
        settings: {title: "资料与权限", icon: "model-configs", hint: "核对执行配置"},
        files: {title: "文件", icon: "folder", hint: "参考目录与文件"},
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
        let selectedTab = null, nextTabId = 0;
        const openTabs = [];
        const borrowed = [], projectBorrowed = [], listeners = [], created = [];
        let groups = null, tabs = null, searchInput = null, searchResults = null;
        let projectResource = null, projectFiles = null, ordinaryNotice = null, projectNotice = null, filePreview = null;

        function listen(node, name, action) {
            if (!node) return;
            node.addEventListener(name, action);
            listeners.push(() => node.removeEventListener(name, action));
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
            if (projectFiles) {
                const entry = resource("a", "打开当前项目文件搜索", "", "skills");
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
            projectResource = resource("a", "当前项目文件", "浏览目录或搜索文件", "skills");
            const projects = resource("a", "项目管理", "查看本机和配对设备上的项目", "agents");
            projects.href = "/console/v3/projects.html";
            const runs = resource("a", "全部运行记录", "查看完整输出和错误编号", "runs");
            runs.href = "/console/v3/runs.html";
            links.append(projectResource, projects, runs);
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
            hide(groups.legacyFiles, !project);
            hide(groups.referenceFiles, project);
            hide(groups.settingsControls, project);
            const activeProject = $("v3UnifiedProjectContext");
            const client = $("v3OrdinaryClientContext");
            const hasSettings = client && !client.hidden;
            hide(groups.settingsHint, !project && Boolean(hasSettings));
            hide(groups.projectFileAccess, !activeProject || activeProject.hidden);
            filePreview?.setVisible(view === "files" && Boolean(activeProject && !activeProject.hidden)
                && !$("v3ContextPanel")?.hidden);
            hide(groups.approvalEmpty, project ? pending || ready
                : pending || ($("chatApprovalHistoryRegion") && !$("chatApprovalHistoryRegion").hidden));
            const fileHref = projectSearchHref();
            if (fileHref !== projectFiles) {
                projectFiles = fileHref;
                hide(projectResource, !fileHref);
                if (fileHref) projectResource.href = fileHref;
                else projectResource.removeAttribute("href");
                updateSearch();
            }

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
                files: section("v3WorkbenchFiles", "会话文件"),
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
            projectLink.href = "/console/v3/projects.html";
            groups.legacyFiles.append(projectLink);
            groups.projectFileAccess = node("div", "", "v3-workbench-project-files");
            groups.referenceFiles = node("div");
            groups.files.append(groups.legacyFiles, groups.projectFileAccess, groups.referenceFiles);
            groups.settingsControls = node("div", "", "v3-workbench-settings-controls");
            groups.settingsHint = node("p", "执行来源与授权由当前项目会话决定。", "field-help");
            groups.settings.append(groups.settingsControls, groups.settingsHint);
            const runLink = node("a", "查看完整运行记录", "button ghost");
            runLink.href = "/console/v3/runs.html";
            groups.runs.append(node("p", "在会话中核对当前运行和停止请求。完整输出、工具调用与错误编号见运行记录。", "field-help"), runLink);
            makeHome();
            selectTab(addTab("home"));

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
                openView("files", true, true);
                sync();
            });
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
                const view = event.target?.closest?.("[data-workbench-view]")?.dataset.workbenchView;
                if (view && Object.hasOwn(views, view)) {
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
                        document, host, container: groups.projectFileAccess, managementLink: $("v3UnifiedProjectFiles")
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
                // 观察真实模块更新的可见性与审批节点；不参与请求，也不依据正文推断审批结果。
                if (host.MutationObserver) {
                    observer = new host.MutationObserver(sync);
                    observer.observe(document.body, {subtree: true, childList: true, attributes: true, attributeFilter: ["hidden"]});
                    const projectLink = $("v3UnifiedProjectFiles");
                    if (projectLink) observer.observe(projectLink, {attributes: true, attributeFilter: ["href"]});
                }
                if ($("v3ProjectConversationNavigation")) layoutHooks.afterProjectClone();
                sync();
            },
            dispose() {
                if (!active) return;
                active = false;
                observer?.disconnect(); observer = null;
                listeners.splice(0).forEach(remove => remove());
                filePreview?.dispose();
                filePreview = null;
                restoreProject();
                restore(borrowed);
                created.splice(0).forEach(value => value.remove());
                openTabs.splice(0).forEach(tab => tab.wrapper.remove());
                document.body.classList.remove("v3-context-wide");
                $("v3WorkbenchExpand")?.setAttribute("aria-pressed", "false");
                $("v3ContextBody")?.removeAttribute("aria-labelledby");
                groups = tabs = searchInput = searchResults = projectResource = null;
                projectFiles = ordinaryNotice = selectedTab = null;
                nextTabId = 0;
                pendingBefore = false;
            }
        };
    }
    return {createWorkspaceAdapter};
});
