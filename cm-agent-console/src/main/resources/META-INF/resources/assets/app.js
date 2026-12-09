(function () {
    "use strict";

    const core = window.CmAgentConsoleCore;
    if (!core) {
        throw new Error("控制台核心脚本未加载");
    }

    // 版本只取页面声明中的固定白名单，不能用 URL 或任意 dataset 值拼接资源路径。
    const consoleVersion = ["v2", "v3"].includes(document.body.dataset.consoleVersion)
        ? document.body.dataset.consoleVersion : "";
    const isMultiPage = Boolean(consoleVersion);
    const consoleBasePath = `/console/${consoleVersion || "v2"}`;
    let currentPage = document.body.dataset.page || "";
    const multiPagePaths = Object.freeze({
        overviewPage: `${consoleBasePath}/overview.html`,
        agentsPage: `${consoleBasePath}/agents.html`,
        modelConfigsPage: `${consoleBasePath}/model-configs.html`,
        toolsPage: `${consoleBasePath}/tools.html`,
        skillsPage: `${consoleBasePath}/skills.html`,
        ...(consoleVersion === "v3" ? {} : {projectsPage: `${consoleBasePath}/projects.html`}),
        localClientPage: `${consoleBasePath}/local-client.html`,
        chatPage: `${consoleBasePath}/chat.html`,
        runsPage: `${consoleBasePath}/runs.html`,
        auditPage: `${consoleBasePath}/audit.html`,
        ...(consoleVersion === "v3" ? {systemSettingsPage: `${consoleBasePath}/settings.html`} : {})
    });

    const HTTP_TOOL_FORM_EXAMPLE = Object.freeze({
        method: "POST",
        urlTemplate: "https://api.example.com/orders/{orderId}",
        parameters: [
            {id: "orderId", parentId: null, name: "orderId", dataType: "STRING", requestLocation: "PATH", description: "订单编号", required: true, exampleValue: "A1001"},
            {id: "status", parentId: null, name: "status", dataType: "STRING", requestLocation: "QUERY", description: "订单状态", required: false, defaultValue: "OPEN", enumValues: ["OPEN", "CLOSED"]},
            {id: "payload", parentId: null, name: "payload", dataType: "ARRAY", requestLocation: "BODY_ROOT", description: "请求体数组", required: true, minItems: 1},
            {id: "payloadItem", parentId: "payload", name: null, dataType: "OBJECT", requestLocation: null, description: "单条请求数据", required: false},
            {id: "p1", parentId: "payloadItem", name: "p1", dataType: "STRING", requestLocation: null, description: "参数一", required: true, exampleValue: "v1"},
            {id: "enabled", parentId: "payloadItem", name: "enabled", dataType: "BOOLEAN", requestLocation: null, description: "是否启用", required: false, defaultValue: false}
        ],
        secretHeaders: {Authorization: "secret/integration/orders-token"},
        timeoutMillis: 3000
    });

    const state = {
        token: "",
        currentUser: null,
        agents: [],
        modelConfigs: [],
        tools: [],
        localExamples: [],
        selectedAgentId: "",
        selectedAgent: null,
        editingAgentId: "",
        selectedModelConfigId: "",
        selectedModelConfig: null,
        editingModelConfigId: "",
        editingModelConfigOrigin: null,
        modelCatalogItems: [],
        selectedToolId: "",
        editingToolId: "",
        runs: [],
        runCursor: "",
        selectedRunId: "",
        conversations: [],
        selectedConversationId: "",
        conversationAgentId: "",
        unifiedNavigation: null,
        chatProject: null,
        chatSource: null,
        chatCreateIntent: null,
        referencedProjectPaths: [],
        pendingApprovals: new Map(),
        approvalSubmissions: new Set(),
        approvalFeedback: new Map(),
        approvalHistory: [],
        approvalHistoryCursor: "",
        approvalHistoryBusy: false,
        approvalHistoryError: "",
        chatBusy: false,
        chatLoading: false,
        activeChatRun: null,
        chatCancelPending: false,
        chatRunStatuses: {},
        chatMessages: [],
        auditEvents: [],
        auditCursor: "",
        localClientDevices: [],
        selectedLocalClientDeviceId: "",
        localClientRevokeArmed: "",
        agentsLoadError: "",
        modelConfigsLoadError: "",
        toolsLoadError: "",
        localExamplesLoadError: "",
        runsLoadError: ""
    };
    const toolPublicationLock = core.createToolPublicationLock();
    const approvalDrafts = core.createApprovalDraftStore();
    const toolLoadRevision = core.createLoadRevisionGate();
    const chatLoadRevision = core.createLoadRevisionGate();
    const approvalHistoryRevision = core.createLoadRevisionGate();
    const conversationLoadRevision = core.createLoadRevisionGate();
    const agentDetailRevision = core.createLoadRevisionGate();
    const agentSkillRevision = core.createLoadRevisionGate();
    const agentProjectToolsRevision = core.createLoadRevisionGate();
    const chatProjectToolsRevision = core.createLoadRevisionGate();
    const PROJECT_TOOL_PROFILES = Object.freeze([
        {
            key: "NONE",
            label: "关闭",
            badge: "已关闭",
            description: "禁止访问任何本机项目文件或命令，仅使用该 Agent 自身业务工具。"
        },
        {
            key: "READ_ONLY",
            label: "仅只读",
            badge: "仅只读",
            description: "可列出项目目录、读取脱敏文件内容、搜索代码（3 项只读工具）。"
        },
        {
            key: "READ_WRITE",
            label: "读写（受控）",
            badge: "读写（受控）",
            description: "包含只读与受控文件修改/撤销（6 项工具，写操作仍走高风险审批）。"
        },
        {
            key: "FULL",
            label: "完整研发",
            badge: "完整研发",
            description: "包含读写与预置固定工具链命令执行（全部 11 项受管项目工具）。"
        }
    ]);
    const PROJECT_TOOL_PROFILE_LABELS = Object.freeze({
        NONE: "已关闭",
        READ_ONLY: "仅只读",
        READ_WRITE: "读写（受控）",
        FULL: "完整研发",
        CUSTOM: "自定义"
    });
    const runDetailRevision = core.createLoadRevisionGate();
    const modelConfigLoadRevision = core.createLoadRevisionGate();
    const modelConfigDetailRevision = core.createLoadRevisionGate();
    const modelCatalogDiscoveryRevision = core.createLoadRevisionGate();
    const localClientLoadRevision = core.createLoadRevisionGate();
    const localExampleInstallLock = core.createToolPublicationLock();
    const localExampleLoadRevision = core.createLoadRevisionGate();
    const localExampleInstallRevision = core.createKeyedLoadRevisionGate();
    const sessionEpoch = core.createSessionEpochGate();
    const workspaceChoice = core.createWorkspaceSelectionState({
        api: {request: (...args) => api.request(...args)},
        getEpoch: () => sessionEpoch.capture(),
        isContextCurrent: context => chatWorkspaceAgent() === context.agent && (state.selectedConversationId || "") === context.conversation,
        getHeaders: () => unifiedChat() && state.chatProject
            ? window.CmAgentV3ConversationNavigation.headersFor(state.chatProject) : {},
        getDefaultSelection: () => unifiedChat() && state.chatProject
            ? {mode: "NONE", workspaceId: null, displayName: "不使用额外参考资料"}
            : {mode: "DEFAULT", workspaceId: null, displayName: "沿用 Agent 配置"},
        onChange: renderWorkspaceChoice
    });
    let nativeWorkspaceSource = "server", readyNativeImport = null, unknownNativeBinding = null;
    const nativeWorkspaceImport = core.createNativeWorkspaceImportState({
        api: {request: (...args) => api.request(...args)}, host: window, getEpoch: () => sessionEpoch.capture(),
        getDirectoryInput: () => $("chatNativeDirectoryInput"),
        getFileInput: () => $("chatNativeFileInput"),
        getContext: () => {
            const choice = workspaceChoice.value();
            return {agent: chatWorkspaceAgent(), conversation: state.selectedConversationId || "", bindingVersion: choice.view?.version,
                editable: !!choice.view?.editable && !state.chatBusy && !state.chatLoading && !state.activeChatRun};
        }, onChange: renderNativeWorkspaceImport
    });

    const submitStateGuard = core.createSubmitStateGuard();
    let pageNavigationRevision = 0;
    let chatRunTimer = null;

    const pageInfo = {
        overviewPage: ["能力总览", "查看当前租户已交付的 Agent 能力与最近活动。"],
        agentsPage: ["Agent 管理", "创建、编辑或删除 Agent，并从模型配置中选择运行模型。"],
        modelConfigsPage: ["模型配置", "管理 Provider、服务地址和默认模型名称。"],
        toolsPage: ["工具治理", "注册 Tool，并向指定 Agent 授予使用权限。"],
        skillsPage: ["技能管理", "导入、查看、启停和更新本租户技能版本。"],
        projectsPage: ["本地项目", "选择本机文件夹，浏览项目文件。"],
        localClientPage: ["本机客户端", "登记客户端设备，并查看或撤销配对。"],
        chatPage: ["会话聊天", "选择 Agent，在同一会话中保留上下文并实时查看回答。"],
        runsPage: ["运行记录", "执行 Agent，并查看运行历史、结果与工具调用。"],
        auditPage: ["审计日志", "追踪当前租户的安全事件和资源操作。"],
        systemSettingsPage: ["系统配置", "在线管理白名单热生效运行策略并查看脱敏部署诊断。"]
    };

    const $ = (id) => document.getElementById(id);
    const api = core.createApiClient({
        fetchImpl: window.fetch.bind(window),
        getToken: () => state.token,
        getSessionEpoch: () => sessionEpoch.capture(),
        onUnauthorized: () => logout("登录状态已失效，请重新登录。")
    });
    const artifactManager = window.CmAgentArtifacts?.createManager({
        api, getSessionEpoch: () => sessionEpoch.capture(), document
    });
    const chatUx = createChatUxController({
        document, window,
        getKey: () => unifiedChat() ? state.selectedConversationId || `draft:${state.chatProject?.source || "ordinary"}:${state.chatProject?.id || ""}`
            : `${state.selectedAgentId}/${state.selectedConversationId}`,
        getEpoch: () => sessionEpoch.capture()
    });

    function setStatus(element, message = "", tone = "neutral") {
        if (!element) return;
        element.textContent = message;
        element.dataset.tone = tone;
        if (element === $("globalStatus")) {
            element.hidden = !message;
        }
    }

    function element(tagName, options = {}) {
        const node = document.createElement(tagName);
        if (options.className) node.className = options.className;
        if (options.text !== undefined) node.textContent = String(options.text);
        if (options.type) node.type = options.type;
        if (options.value !== undefined) node.value = String(options.value);
        return node;
    }

    async function withSubmitState(button, action) {
        const originalText = button.textContent;
        const pendingText = "处理中…";
        const ticket = submitStateGuard.begin(button, sessionEpoch.capture());
        button.disabled = true;
        button.textContent = pendingText;
        try {
            return await action();
        } finally {
            if (!submitStateGuard.finish(ticket, sessionEpoch.capture())) return;
            button.disabled = false;
            if (button.textContent === pendingText) button.textContent = originalText;
        }
    }

    async function login() {
        const loginSession = sessionEpoch.capture();
        const username = $("loginUsername").value.trim();
        const password = $("loginPassword").value;
        if (!username || !password) {
            setStatus($("loginStatus"), "请输入用户名和密码。", "error");
            return;
        }

        setStatus($("loginStatus"), "正在验证身份…", "neutral");
        try {
            await withSubmitState($("loginBtn"), async () => {
                // 登录提交本身返回 401 代表凭据校验失败，不应触发全局注销导致登录按钮与提示卡死。
                const result = await api.request("/api/auth/login", {
                    method: "POST",
                    body: JSON.stringify({username, password}),
                    skipUnauthorizedHandler: true
                });
                if (!sessionEpoch.isCurrent(loginSession)) return;
                const accessToken = result?.accessToken || "";
                if (!accessToken) throw new Error("登录响应未包含访问令牌。");
                // 多页面版本以 HttpOnly Cookie 为跨文档会话主链路；内存令牌只兼容会隔离跨文档 Cookie 的嵌入式浏览器。
                state.token = accessToken;
                state.currentUser = await api.request("/api/auth/me", {skipUnauthorizedHandler: true});
                if (!sessionEpoch.isCurrent(loginSession)) return;
                sessionEpoch.invalidate();
                workspaceChoice.reset(); nativeWorkspaceImport.reset();
                const activeSession = sessionEpoch.capture();
                $("loginPassword").value = "";
                if (isMultiPage) {
                    await redirectAfterLogin();
                    return;
                }
                showConsole();
                await loadInitialData(activeSession);
            });
        } catch (error) {
            if (!sessionEpoch.isCurrent(loginSession)) return;
            const hadToken = Boolean(state.token);
            state.token = "";
            state.currentUser = null;
            if (hadToken) clearServerSession();
            if ($("loginPassword")) $("loginPassword").value = "";
            setStatus($("loginStatus"), error.message, "error");
        }
    }

    async function redirectAfterLogin() {
        const returnTo = new URLSearchParams(window.location.search).get("returnTo");
        // returnTo 只能命中当前版本的固定页面，拒绝跨版本或外站跳转。
        const defaultPath = consoleVersion === "v3" ? multiPagePaths.chatPage : multiPagePaths.overviewPage;
        const allowedPath = Object.values(multiPagePaths).includes(returnTo) ? returnTo : defaultPath;
        await loadMultiPage(allowedPath, {replaceHistory: true});
    }

    function pageIdForPath(path) {
        return Object.keys(multiPagePaths).find((pageId) => multiPagePaths[pageId] === path) || "";
    }

    async function loadMultiPage(targetPath, options = {}) {
        // 保留跨页 URL 的查询参数与锚点，拉取 HTML 仍只使用白名单校验后的纯 pathname。
        const rawTarget = String(targetPath || "");
        const hashIndex = rawTarget.indexOf("#");
        const beforeHash = hashIndex >= 0 ? rawTarget.slice(0, hashIndex) : rawTarget;
        const hash = hashIndex >= 0 ? rawTarget.slice(hashIndex) : "";
        const queryIndex = beforeHash.indexOf("?");
        let pathname = queryIndex >= 0 ? beforeHash.slice(0, queryIndex) : beforeHash;
        const search = queryIndex >= 0 ? beforeHash.slice(queryIndex) : "";
        // V3 已下线独立项目管理页；旧书签或残留链接在前端同步收敛到统一聊天工作区。
        if (consoleVersion === "v3" && pathname === "/console/v3/projects.html") {
            pathname = "/console/v3/chat.html";
        }
        const pageId = pageIdForPath(pathname);
        if (!pageId) throw new Error("目标控制台页面不受支持。");

        const revision = ++pageNavigationRevision;
        const response = await window.fetch(pathname, {
            headers: {Accept: "text/html"},
            credentials: "same-origin"
        });
        if (!response.ok) {
            throw new Error(`页面加载失败(${response.status})，请稍后重试。`);
        }
        const markup = await response.text();
        if (revision !== pageNavigationRevision) return false;

        const nextDocument = new DOMParser().parseFromString(markup, "text/html");
        if (nextDocument.body.dataset.consoleVersion !== consoleVersion
                || nextDocument.body.dataset.page !== pageId) {
            throw new Error("页面内容与目标版本不匹配，请刷新后重试。");
        }

        sessionEpoch.invalidate();
        workspaceChoice.reset(); nativeWorkspaceImport.reset();
        disposeSkillPages();
        submitStateGuard.invalidateAll();
        chatUx.reset();
        state.chatBusy = false;
        toolLoadRevision.invalidate();
        agentDetailRevision.invalidate();
        modelConfigLoadRevision.invalidate();
        modelConfigDetailRevision.invalidate();
        modelCatalogDiscoveryRevision.invalidate();
        localExampleLoadRevision.invalidate();
        localExampleInstallRevision.invalidateAll();
        localClientLoadRevision.invalidate();
        const nextNodes = Array.from(nextDocument.body.children)
            .filter((node) => node.tagName !== "SCRIPT")
            .map((node) => document.importNode(node, true));
        document.body.replaceChildren(...nextNodes);
        document.body.dataset.consoleVersion = consoleVersion;
        document.body.dataset.page = pageId;
        document.title = nextDocument.title;
        currentPage = pageId;

        if (options.updateHistory !== false) {
            const method = options.replaceHistory ? "replaceState" : "pushState";
            window.history[method]({consolePage: pageId}, "", `${pathname}${search}${hash}`);
        }
        const anchorTarget = hash.length > 1 && typeof document.getElementById === "function"
            ? document.getElementById(hash.slice(1))
            : null;
        if (anchorTarget && typeof anchorTarget.scrollIntoView === "function") {
            anchorTarget.scrollIntoView({block: "start"});
        } else {
            window.scrollTo({top: 0, left: 0});
        }
        bindPageControls();
        toggleHttpConfigFields();
        await initializeMultiPage(options.workspaceTarget);
        return true;
    }

    // 跨页导航只替换 body，不重新执行目标脚本；旧组件仍持有旧 DOM 与请求状态，必须先释放再重建。
    function disposeSkillPages() {
        artifactManager?.dispose();
        state.skillsPage?.dispose();
        state.sandboxPage?.dispose();
        state.projectsPage?.dispose();
        state.clientProjectsPage?.dispose();
        state.projectChatPage?.dispose();
        state.chatProjectOperationsPanel?.dispose();
        state.runProjectOperationsPanel?.dispose();
        state.systemSettingsPage?.dispose();
        state.unifiedNavigation?.dispose();
        state.unifiedNavigation = null;
        state.skillsPage = null;
        state.sandboxPage = null;
        state.projectsPage = null;
        state.clientProjectsPage = null;
        state.projectChatPage = null;
        state.chatProjectOperationsPanel = null;
        state.runProjectOperationsPanel = null;
        state.systemSettingsPage = null;
        state.projectToolsInstalling = false;
        state.projectToolsInstallUnknown = false;
        if (consoleVersion === "v3") window.CmAgentV3?.dispose?.();
    }

    function reportPageNavigationError(error) {
        const status = $("globalStatus") || $("loginStatus");
        setStatus(status, error.message, "error");
    }

    function loginPath() {
        const currentPath = multiPagePaths[currentPage];
        return currentPath
            ? `${consoleBasePath}/login.html?returnTo=${encodeURIComponent(currentPath)}`
            : `${consoleBasePath}/login.html`;
    }

    async function clearServerSession() {
        try {
            await window.fetch("/api/auth/logout", {method: "POST", credentials: "same-origin"});
        } catch {
            // 本地状态仍会立即清空；网络恢复后，服务端 JWT 也会按自身有效期失效。
        }
    }

    async function logout(message = "已安全退出。", redirectTarget = "") {
        sessionEpoch.invalidate();
        workspaceChoice.reset(); nativeWorkspaceImport.reset();
        chatUx.reset();
        if (isMultiPage) state.chatBusy = false;
        disposeSkillPages();
        submitStateGuard.invalidateAll();
        toolLoadRevision.invalidate();
        agentDetailRevision.invalidate();
        modelConfigLoadRevision.invalidate();
        modelConfigDetailRevision.invalidate();
        modelCatalogDiscoveryRevision.invalidate();
        localExampleLoadRevision.invalidate();
        localExampleInstallRevision.invalidateAll();
        localClientLoadRevision.invalidate();
        state.token = "";
        state.currentUser = null;
        state.agents = [];
        state.modelConfigs = [];
        state.tools = [];
        state.localExamples = [];
        state.selectedAgentId = "";
        state.selectedAgent = null;
        state.selectedModelConfigId = "";
        state.selectedModelConfig = null;
        state.editingModelConfigId = "";
        state.selectedToolId = "";
        state.conversations = [];
        state.selectedConversationId = "";
        state.conversationAgentId = "";
        state.chatProject = null;
        state.chatSource = null;
        state.chatCreateIntent = null;
        state.pendingApprovals.clear();
        state.approvalSubmissions.clear();
        state.approvalFeedback.clear();
        approvalDrafts.clear();
        resetApprovalHistory();
        state.chatLoading = false;
        setActiveChatRun(null);
        state.chatCancelPending = false;
        state.chatRunStatuses = {};
        chatLoadRevision.invalidate();
        conversationLoadRevision.invalidate();
        if (isMultiPage) {
            state.editingToolId = "";
            state.runs = [];
            state.runCursor = "";
            state.selectedRunId = "";
            state.auditEvents = [];
            state.auditCursor = "";
            state.agentsLoadError = "";
            state.modelConfigsLoadError = "";
            state.toolsLoadError = "";
            state.localExamplesLoadError = "";
            state.runsLoadError = "";
            await clearServerSession();
            if (currentPage === "login" && !redirectTarget) {
                // 已停留在登录页时直接复位表单状态，避免不必要的页面整页重定向。
                const loginButton = $("loginBtn");
                if (loginButton) {
                    submitStateGuard.invalidate(loginButton);
                    loginButton.disabled = false;
                    loginButton.textContent = consoleVersion === "v3" ? "进入工作区" : "登录控制台";
                }
                setStatus($("loginStatus"), message, "neutral");
                return;
            }
            window.location.replace(redirectTarget || loginPath());
            return;
        }
        resetToolForm();
        state.runs = [];
        state.runCursor = "";
        state.selectedRunId = "";
        state.auditEvents = [];
        state.auditCursor = "";
        state.agentsLoadError = "";
        state.modelConfigsLoadError = "";
        state.toolsLoadError = "";
        state.localExamplesLoadError = "";
        state.runsLoadError = "";
        state.localClientDevices = [];
        state.selectedLocalClientDeviceId = "";
        state.localClientRevokeArmed = "";
        $("loginPassword").value = "";
        $("consoleView").hidden = true;
        $("loginView").hidden = false;
        $("currentUser").textContent = "—";
        renderAgents();
        renderTools();
        renderLocalExamples();
        updateAgentOptions();
        renderRuns();
        renderAudit();
        updateOverview();
        resetSessionViews();
        setStatus($("globalStatus"));
        setStatus($("loginStatus"), message, "neutral");
        await clearServerSession();
    }

    function resetSessionViews() {
        [
            ["loginBtn", "登录控制台"],
            ["createAgentBtn", "创建 Agent"],
            ["createToolBtn", "注册 Tool"],
            ["grantToolBtn", "确认授权"],
            ["debugToolBtn", "执行调试"],
            ["runBtn", "执行运行"]
        ].forEach(([id, text]) => {
            const button = $(id);
            if (!button) return;
            submitStateGuard.invalidate(button);
            button.disabled = false;
            button.textContent = text;
        });
        if ($("runInput")) $("runInput").value = "";
        if ($("debugInput")) $("debugInput").value = "{}";
        if ($("debugConfirmedToolName")) $("debugConfirmedToolName").value = "";
        renderMessage($("runDetail"), "选择一条运行记录查看详情。");
        renderMessage($("debugResult"), "调试结果将显示在这里。");
        ["agentFormStatus", "toolFormStatus", "grantFormStatus", "runFormStatus", "debugFormStatus", "localExampleStatus"]
            .forEach((id) => setStatus($(id)));
    }

    function showConsole() {
        if (isMultiPage) {
            redirectAfterLogin();
            return;
        }
        $("loginView").hidden = true;
        $("consoleView").hidden = false;
        $("currentUser").textContent = state.currentUser?.displayName
            || state.currentUser?.principalId
            || "当前用户";
        navigate("overviewPage");
    }

    function navigate(pageId) {
        if (isMultiPage) {
            const target = multiPagePaths[pageId] || multiPagePaths.overviewPage;
            loadMultiPage(target).catch(reportPageNavigationError);
            return;
        }
        const info = pageInfo[pageId] || pageInfo.overviewPage;
        document.querySelectorAll(".page-view").forEach((page) => {
            page.hidden = page.id !== pageId;
        });
        document.querySelectorAll("#sidebarNav [data-page]").forEach((button) => {
            const active = button.dataset.page === pageId;
            button.classList.toggle("active", active);
            if (active) button.setAttribute("aria-current", "page");
            else button.removeAttribute("aria-current");
        });
        $("pageTitle").textContent = info[0];
        $("pageSubtitle").textContent = info[1];
        if (pageId === "runsPage" && state.selectedAgentId && !state.runs.length) {
            Promise.all([loadRuns({append: false}), loadConversations(state.selectedAgentId)])
                .catch((error) => setStatus($("runFormStatus"), error.message, "error"));
        }
        if (pageId === "auditPage" && !state.auditEvents.length) {
            loadAudit({append: false}).catch((error) => setStatus($("globalStatus"), error.message, "error"));
        }
    }

    async function loadInitialData(session = sessionEpoch.capture(), workspaceTarget) {
        setStatus($("globalStatus"), "正在加载当前租户资源…");
        try {
            if (isMultiPage) {
                const partialWarning = await loadCurrentPage(session, workspaceTarget);
                if (!sessionEpoch.isCurrent(session)) return;
                if (partialWarning) {
                    setStatus($("globalStatus"), partialWarning, "error");
                } else {
                    setStatus($("globalStatus"));
                }
                return;
            }
            await Promise.all([loadAgents(session), loadTools(undefined, session), loadLocalExamples(undefined, false, session)]);
            if (!sessionEpoch.isCurrent(session)) return;
            if (state.selectedAgentId) {
                await Promise.all([loadRuns({append: false}), loadConversations(state.selectedAgentId)]);
            }
            if (!sessionEpoch.isCurrent(session)) return;
            setStatus($("globalStatus"));
        } catch (error) {
            if (!sessionEpoch.isCurrent(session)) return;
            setStatus($("globalStatus"), error.message, "error");
        }
    }

    /** 汇总多接口并行加载时的局部失败，避免单一非关键接口 5xx 阻断整页可用内容。 */
    function formatPartialLoadFailures(failures) {
        const items = failures.filter(([, message]) => Boolean(message));
        if (!items.length) return "";
        const summary = items.map(([label, message]) => `${label}（${message}）`).join("；");
        return `部分数据加载失败：${summary}。其余已加载内容可继续使用。`;
    }

    async function loadCurrentPage(session, workspaceTarget) {
        if (currentPage !== "chatPage" && hasWorkspaceSidebar()) {
            void initializeWorkspaceSidebar({openConversation: false});
        }
        switch (currentPage) {
            case "overviewPage": {
                state.agentsLoadError = "";
                state.toolsLoadError = "";
                state.modelConfigsLoadError = "";
                state.runsLoadError = "";
                const [agentsResult, toolsResult, modelsResult] = await Promise.allSettled([
                    loadAgents(session),
                    loadTools(undefined, session),
                    loadModelConfigs(undefined, session)
                ]);
                if (!sessionEpoch.isCurrent(session)) return "";
                if (agentsResult.status === "rejected") {
                    state.agents = [];
                    state.agentsLoadError = agentsResult.reason?.message || "加载失败";
                }
                if (toolsResult.status === "rejected") {
                    state.tools = [];
                    state.toolsLoadError = toolsResult.reason?.message || "加载失败";
                }
                if (modelsResult.status === "rejected") {
                    state.modelConfigs = [];
                    state.modelConfigsLoadError = modelsResult.reason?.message || "加载失败";
                }
                if (state.selectedAgentId) {
                    try {
                        await loadRuns({append: false});
                    } catch (error) {
                        if (!sessionEpoch.isCurrent(session)) return "";
                        state.runs = [];
                        state.runsLoadError = error.message || "加载失败";
                    }
                }
                if (!sessionEpoch.isCurrent(session)) return "";
                updateOverview();
                return formatPartialLoadFailures([
                    ["Agent 列表", state.agentsLoadError],
                    ["工具列表", state.toolsLoadError],
                    ["模型配置", state.modelConfigsLoadError],
                    ["运行记录", state.runsLoadError]
                ]);
            }
            case "agentsPage": {
                state.agentsLoadError = "";
                state.toolsLoadError = "";
                state.modelConfigsLoadError = "";
                // 工具或模型目录局部失败时仍继续加载 Agent 列表，避免管理页被非核心依赖 5xx 卡死在“正在加载”。
                const [toolsResult, modelsResult] = await Promise.allSettled([
                    loadTools(undefined, session),
                    loadModelConfigs(undefined, session)
                ]);
                if (!sessionEpoch.isCurrent(session)) return "";
                if (toolsResult.status === "rejected") {
                    state.tools = [];
                    state.toolsLoadError = toolsResult.reason?.message || "加载失败";
                }
                if (modelsResult.status === "rejected") {
                    state.modelConfigs = [];
                    state.modelConfigsLoadError = modelsResult.reason?.message || "加载失败";
                }
                try {
                    await loadAgents(session);
                } catch (error) {
                    if (!sessionEpoch.isCurrent(session)) return "";
                    state.agents = [];
                    state.selectedAgentId = "";
                    state.selectedAgent = null;
                    state.agentsLoadError = error.message || "加载失败";
                    renderAgents();
                    updateAgentModelOptions();
                }
                if (!sessionEpoch.isCurrent(session)) return "";
                return formatPartialLoadFailures([
                    ["Agent 列表", state.agentsLoadError],
                    ["工具目录", state.toolsLoadError],
                    ["模型配置", state.modelConfigsLoadError]
                ]);
            }
            case "modelConfigsPage":
                await loadModelConfigs(undefined, session);
                return "";
            case "toolsPage": {
                state.agentsLoadError = "";
                state.toolsLoadError = "";
                state.localExamplesLoadError = "";
                const [agentsResult, toolsResult] = await Promise.allSettled([
                    loadAgents(session),
                    loadTools(undefined, session),
                    loadLocalExamples(undefined, false, session),
                    typeof loadProjectToolCatalog === "function" ? loadProjectToolCatalog(session) : Promise.resolve()
                ]);
                if (!sessionEpoch.isCurrent(session)) return "";
                if (agentsResult.status === "rejected") {
                    state.agents = [];
                    state.agentsLoadError = agentsResult.reason?.message || "加载失败";
                    updateAgentOptions();
                }
                if (toolsResult.status === "rejected") {
                    state.tools = [];
                    state.selectedToolId = "";
                    state.toolsLoadError = toolsResult.reason?.message || "加载失败";
                    renderTools();
                    updateToolOptions();
                    updateDebugToolOptions();
                }
                return formatPartialLoadFailures([
                    ["工具列表", state.toolsLoadError],
                    ["内置示例目录", state.localExamplesLoadError],
                    ["Agent 列表", state.agentsLoadError]
                ]);
            }
            case "skillsPage":
                if (window.CmAgentSkills && !state.skillsPage) {
                    state.skillsPage = window.CmAgentSkills.createSkillPage({
                        api,
                        artifacts: artifactManager,
                        getSessionEpoch: () => sessionEpoch.capture(),
                        getPermissions: () => state.currentUser?.permissions || [],
                        document
                    });
                    state.skillsPage.mount();
                }
                if (window.CmAgentSandboxEndpoints && !state.sandboxPage) {
                    state.sandboxPage = window.CmAgentSandboxEndpoints.createSandboxPage({
                        api, getSessionEpoch: () => sessionEpoch.capture(),
                        getPermissions: () => state.currentUser?.permissions || [], document
                    });
                    state.sandboxPage.mount();
                }
                return "";
            case "projectsPage":
                if (window.CmAgentLocalProjects && !state.projectsPage) {
                    state.projectsPage = window.CmAgentLocalProjects.createProjectPage({
                        api, document, host: window, getSessionEpoch: () => sessionEpoch.capture()
                    });
                    await state.projectsPage.mount();
                }
                if (window.CmAgentClientProjects && !state.clientProjectsPage) {
                    state.clientProjectsPage = window.CmAgentClientProjects.createClientProjectPage({
                        api, document, host: window, getSessionEpoch: () => sessionEpoch.capture()
                    });
                    await state.clientProjectsPage.mount();
                }
                return "";
            case "localClientPage":
                await loadLocalClientDevices(session);
                return "";
            case "chatPage":
                if (!unifiedChat() && $("projectChatWorkspace") && window.CmAgentLocalProjects && window.CmAgentProjectDevelopment && !state.projectChatPage) {
                    state.projectChatPage = window.CmAgentLocalProjects.createChatPage({api, document, host: window,
                        getSessionEpoch: () => sessionEpoch.capture(),
                        layoutHooks: consoleVersion === "v3" ? window.CmAgentV3Chat?.layoutHooks : undefined});
                    void state.projectChatPage.mount();
                }
                await loadAgents(session);
                if (sessionEpoch.isCurrent(session)) await initializeChatPage(workspaceTarget);
                return "";
            case "runsPage": {
                await loadAgents(session);
                if (!sessionEpoch.isCurrent(session)) return "";
                const query = new URLSearchParams(window.location.search);
                const linkedAgentId = query.get("agentId");
                const linkedRunId = query.get("runId");
                if (linkedAgentId && state.agents.some((agent) => agent.id === linkedAgentId)) {
                    state.selectedAgentId = linkedAgentId;
                    if ($("runAgentSelect")) $("runAgentSelect").value = linkedAgentId;
                }
                if (state.selectedAgentId) {
                    const tasks = [loadRuns({append: false})];
                    if ($("runConversationSelect")) {
                        tasks.push(loadConversations(state.selectedAgentId));
                    }
                    await Promise.all(tasks);
                    if (sessionEpoch.isCurrent(session)) {
                        const targetRunId = linkedRunId || (!$("runForm") ? state.runs[0]?.id : "");
                        if (targetRunId) await loadRunDetail(targetRunId);
                    }
                }
                return "";
            }
            case "auditPage":
                await loadAudit({append: false});
                return "";
            case "systemSettingsPage":
                if (window.CmAgentV3SystemSettings && !state.systemSettingsPage) {
                    state.systemSettingsPage = window.CmAgentV3SystemSettings.createPage({
                        api,
                        document,
                        core,
                        getSessionEpoch: () => sessionEpoch.capture()
                    });
                    await state.systemSettingsPage.mount();
                }
                return "";
            default:
                return "";
        }
    }

    async function loadAgents(session = sessionEpoch.capture()) {
        const agents = await api.request("/api/agents");
        if (!sessionEpoch.isCurrent(session)) return false;
        state.agentsLoadError = "";
        state.agents = Array.isArray(agents) ? agents : [];
        if (!state.agents.some((agent) => agent.id === state.selectedAgentId)) {
            state.selectedAgentId = state.agents[0]?.id || "";
        }
        renderAgents();
        updateAgentModelOptions();
        updateAgentOptions();
        updateOverview();
        if (state.selectedAgentId && $("agentDetail")) {
            await selectAgent(state.selectedAgentId, undefined, session);
        }
        return true;
    }

    async function selectAgent(
        agentId,
        revision = agentDetailRevision.issue(),
        session = sessionEpoch.capture()
    ) {
        if (!sessionEpoch.isCurrent(session)) return false;
        state.selectedAgentId = agentId;
        renderAgents();
        try {
            const agent = await api.request(`/api/agents/${encodeURIComponent(agentId)}`);
            if (!sessionEpoch.isCurrent(session)
                    || !agentDetailRevision.isCurrent(revision)
                    || state.selectedAgentId !== agentId) {
                return false;
            }
            state.selectedAgent = agent;
            renderAgentDetail(agent);
            void loadAgentSkillBindings(agent.id, agentSkillRevision.issue(), session);
            if (typeof loadAgentProjectTools === "function") {
                void loadAgentProjectTools(agent.id, agentProjectToolsRevision.issue(), session);
            }
            return true;
        } catch (error) {
            if (!sessionEpoch.isCurrent(session)
                    || !agentDetailRevision.isCurrent(revision)
                    || state.selectedAgentId !== agentId) {
                return false;
            }
            state.selectedAgent = null;
            renderMessage($("agentDetail"), error.message, true);
            return false;
        }
    }

    function renderAgents() {
        const container = $("agentList");
        if (!container) return;
        container.replaceChildren();
        if (!state.agents.length) {
            container.append(emptyState(state.agentsLoadError
                ? `Agent 列表加载失败：${state.agentsLoadError}`
                : "暂无 Agent，可在右侧创建。"));
            renderMessage($("agentDetail"), state.agentsLoadError ? "Agent 列表加载失败，请稍后刷新重试。" : "选择 Agent 查看详情。", Boolean(state.agentsLoadError));
            return;
        }
        state.agents.forEach((agent) => {
            const button = element("button", {className: "resource-item", type: "button"});
            button.classList.toggle("active", agent.id === state.selectedAgentId);
            button.append(element("strong", {text: agent.name || "未命名 Agent"}));
            button.append(element("span", {text: `${agent.modelName || "未配置模型"} · ${agent.enabled ? "已启用" : "已停用"}`}));
            button.addEventListener("click", () => selectAgent(agent.id));
            container.append(button);
        });
    }

    function renderAgentDetail(agent) {
        $("agentDetailPanel")?.removeAttribute("hidden");
        $("agentFormPanel")?.setAttribute("hidden", "");
        const container = $("agentDetail");
        if (!container) return;
        const heading = element("div", {className: "panel-heading"});
        const titleGroup = element("div");
        titleGroup.append(element("p", {className: "eyebrow", text: "Agent 详情"}));
        titleGroup.append(element("h2", {text: agent.name || "未命名 Agent"}));
        heading.append(titleGroup);
        const dl = definitionList([
            ["ID", agent.id],
            ["模型配置", modelConfigDisplayName(agent.modelProviderId)],
            ["模型", agent.modelName],
            ["状态", agent.enabled ? "已启用" : "已停用"],
            ["温度", agent.temperature],
            ["最大迭代", agent.maxIterations],
            ["工具数量", Array.isArray(agent.toolIds) ? agent.toolIds.length : 0],
            ["System Prompt", agent.systemPrompt]
        ]);
        const projectToolsSection = element("section", {className: "detail-section agent-project-tools-section"});
        projectToolsSection.id = "agentProjectToolsSection";
        projectToolsSection.hidden = true;
        const toolsSection = element("section", {className: "detail-section"});
        toolsSection.append(element("h3", {text: "已关联工具"}));
        const toolIds = Array.isArray(agent.toolIds) ? agent.toolIds : [];
        if (!toolIds.length) {
            toolsSection.append(emptyState("该 Agent 尚未关联工具。"));
        } else {
            toolIds.forEach((toolId) => {
                const tool = state.tools.find((item) => item.id === toolId);
                const row = element("article", {className: "tool-card"});
                row.append(element("strong", {text: tool?.name || toolId}));
                const actions = element("div", {className: "tool-actions"});
                const revokeButton = element("button", {
                    className: "button ghost",
                    type: "button",
                    text: "解除关联"
                });
                revokeButton.addEventListener("click", () => revokeToolGrant(agent, tool || {id: toolId}, revokeButton));
                actions.append(revokeButton);
                row.append(actions);
                toolsSection.append(row);
            });
        }
        const skillsSection = element("section", {className: "detail-section"});
        skillsSection.id = "agentSkillBindings";
        skillsSection.append(
                element("h3", {text: "已绑定技能"}),
                emptyState("正在加载技能绑定。")
        );
        if ($("agentModelConfigId")) {
            const actions = element("div", {className: "tool-actions"});
            const editButton = element("button", {className: "button", type: "button", text: "编辑"});
            editButton.addEventListener("click", () => editAgent(agent));
            const deleteButton = element("button", {className: "button danger", type: "button", text: "删除"});
            deleteButton.addEventListener("click", () => deleteAgent(agent, deleteButton));
            actions.append(editButton, deleteButton);
            if (isMultiPage && currentPage === "agentsPage") {
                // 动作进入标题区域，同时保持视觉顺序与键盘顺序一致；旧版仍沿用原有位置。
                heading.append(actions);
                container.replaceChildren(heading, dl, projectToolsSection, toolsSection, skillsSection);
            } else {
                container.replaceChildren(heading, dl, projectToolsSection, toolsSection, skillsSection, actions);
            }
            return;
        }
        container.replaceChildren(heading, dl, projectToolsSection, toolsSection, skillsSection);
    }

    async function loadAgentProjectTools(agentId, revision, session) {
        const section = $("agentProjectToolsSection");
        if (!section) return;
        section.hidden = true;
        try {
            const view = await api.request(`/api/projects/tools/agents/${encodeURIComponent(agentId)}`, {
                headers: {"X-CM-Agent-Local-Project": "1"}
            });
            if (!sessionEpoch.isCurrent(session)
                    || !agentProjectToolsRevision.isCurrent(revision)
                    || state.selectedAgentId !== agentId) return;
            renderAgentProjectTools(agentId, view);
        } catch (error) {
            if (!sessionEpoch.isCurrent(session)
                    || !agentProjectToolsRevision.isCurrent(revision)
                    || state.selectedAgentId !== agentId) return;
            // 未启用本机项目能力或当前主体无项目查看权限时静默隐藏，不影响普通租户体验。
            section.hidden = true;
        }
    }

    function renderAgentProjectTools(agentId, view, statusMessage = "", statusTone = "neutral") {
        const section = $("agentProjectToolsSection");
        if (!section) return;
        section.hidden = false;
        const header = element("div", {className: "agent-project-tools-header"});
        header.append(element("h3", {text: "项目工作区能力"}));
        const profileLabel = PROJECT_TOOL_PROFILE_LABELS[view?.profile] || "自定义";
        const countSuffix = Array.isArray(view?.grantedTools) && view.grantedTools.length
                ? ` · ${view.grantedTools.length} 项` : "";
        const badge = element("span", {
            className: "agent-project-tools-badge",
            text: `${profileLabel}${countSuffix}`
        });
        badge.dataset.active = view?.readable ? "true" : "false";
        header.append(badge);

        const help = element("p", {
            className: "field-help",
            text: view?.manageable
                    ? "点击下方档位即可自动登记并同步该 Agent 的本机项目固定工具授权，不影响普通 HTTP/MCP 业务工具。"
                    : "仅展示当前 Agent 的本机项目访问能力；调整档位需要项目管理与工具授权权限。"
        });

        const grid = element("div", {className: "agent-project-profile-grid"});
        grid.setAttribute("role", "group");
        grid.setAttribute("aria-label", "选择本机项目工作区能力档位");
        const statusEl = element("p", {className: "form-status"});
        statusEl.id = "agentProjectToolsStatus";
        statusEl.setAttribute("role", "status");
        statusEl.setAttribute("aria-live", "polite");
        if (statusMessage) setStatus(statusEl, statusMessage, statusTone);

        PROJECT_TOOL_PROFILES.forEach((item) => {
            const btn = element("button", {className: "agent-project-profile-card", type: "button"});
            btn.dataset.profile = item.key;
            const isActive = view?.profile === item.key;
            btn.classList.toggle("active", isActive);
            btn.setAttribute("aria-pressed", isActive ? "true" : "false");
            btn.disabled = !view?.manageable;
            btn.append(element("strong", {text: item.label}), element("span", {text: item.description}));
            if (view?.manageable) {
                btn.addEventListener("click", () => {
                    if (view?.profile === item.key) return;
                    void updateAgentProjectToolsProfile(agentId, item.key, grid, statusEl);
                });
            }
            grid.append(btn);
        });

        section.replaceChildren(header, help, grid, statusEl);
    }

    async function updateAgentProjectToolsProfile(agentId, profile, grid, statusEl) {
        const session = sessionEpoch.capture();
        const buttons = Array.from(grid.querySelectorAll("button"));
        buttons.forEach((btn) => { btn.disabled = true; });
        const label = PROJECT_TOOL_PROFILE_LABELS[profile] || profile;
        setStatus(statusEl, `正在切换项目能力为「${label}」…`, "neutral");
        try {
            const updated = await api.request(`/api/projects/tools/agents/${encodeURIComponent(agentId)}`, {
                method: "PUT",
                headers: {"X-CM-Agent-Local-Project": "1"},
                body: JSON.stringify({profile})
            });
            if (!sessionEpoch.isCurrent(session) || state.selectedAgentId !== agentId) return;
            await loadTools(undefined, session).catch(() => {});
            const refreshedAgent = await api.request(`/api/agents/${encodeURIComponent(agentId)}`).catch(() => null);
            if (!sessionEpoch.isCurrent(session) || state.selectedAgentId !== agentId) return;
            if (refreshedAgent) {
                state.selectedAgent = refreshedAgent;
                renderAgentDetail(refreshedAgent);
                void loadAgentSkillBindings(refreshedAgent.id, agentSkillRevision.issue(), session);
            }
            renderAgentProjectTools(agentId, updated, `项目能力已更新为「${label}」。`, "success");
        } catch (error) {
            if (!sessionEpoch.isCurrent(session) || state.selectedAgentId !== agentId) return;
            buttons.forEach((btn) => { btn.disabled = false; });
            setStatus(statusEl, error.message || "更新项目能力失败。", "error");
        }
    }

    async function loadAgentSkillBindings(agentId, revision, session) {
        try {
            const [bindings, page] = await Promise.all([
                api.request(`/api/agents/${encodeURIComponent(agentId)}/skills`),
                api.request("/api/skills?page=0&size=100")
            ]);
            if (!sessionEpoch.isCurrent(session)
                    || !agentSkillRevision.isCurrent(revision)
                    || state.selectedAgentId !== agentId) return;
            renderAgentSkillBindings(agentId, bindings, page?.items || []);
        } catch (error) {
            if (!sessionEpoch.isCurrent(session)
                    || !agentSkillRevision.isCurrent(revision)
                    || state.selectedAgentId !== agentId) return;
            const section = $("agentSkillBindings");
            if (!section) return;
            section.replaceChildren(
                    element("h3", {text: "已绑定技能"}),
                    emptyState(`技能绑定读取失败：${error.message}`)
            );
        }
    }

    function renderAgentSkillBindings(agentId, bindings, skills) {
        const section = $("agentSkillBindings");
        if (!section) return;
        section.replaceChildren(element("h3", {text: "已绑定技能"}));
        const items = Array.isArray(bindings) ? bindings : [];
        if (!items.length) {
            section.append(emptyState("该 Agent 尚未绑定技能。"));
        } else {
            items.forEach((binding) => {
                const row = element("article", {className: "tool-card"});
                row.append(element("strong", {text: binding.name || binding.skillId}));
                row.append(element("p", {
                    className: "field-help",
                    text: `${binding.description || "未提供技能说明"} · v${binding.versionNo || "—"}${binding.enabled ? "" : " · 已停用"}`
                }));
                if (canManageAgentSkillBindings()) {
                    const actions = element("div", {className: "tool-actions"});
                    const unbindButton = element("button", {
                        className: "button ghost", type: "button", text: "解除绑定"
                    });
                    unbindButton.addEventListener("click", () => unbindAgentSkill(agentId, binding, unbindButton));
                    actions.append(unbindButton);
                    row.append(actions);
                    appendBindingStrategyControls(agentId, binding, row);
                }
                section.append(row);
            });
        }
        if (!canManageAgentSkillBindings()) return;
        const boundIds = new Set(items.map((item) => item.skillId));
        const candidates = (Array.isArray(skills) ? skills : [])
                .filter((skill) => skill.enabled && !boundIds.has(skill.id));
        if (!candidates.length) {
            section.append(emptyState("没有可绑定的已启用技能。"));
            return;
        }
        const controls = element("div", {className: "tool-actions"});
        const select = element("select", {className: "inline-select"});
        select.setAttribute("aria-label", "选择要绑定的技能");
        candidates.forEach((skill) => {
            const candidate = element("option", {text: `${skill.name || skill.id} · v${skill.currentVersionNo || "—"}`});
            candidate.value = skill.id;
            select.append(candidate);
        });
        const bindButton = element("button", {className: "button", type: "button", text: "绑定技能"});
        bindButton.addEventListener("click", () => bindAgentSkill(agentId, select.value, bindButton));
        controls.append(select, bindButton);
        section.append(controls);
    }

    function canManageAgentSkillBindings() {
        const permissions = state.currentUser?.permissions || [];
        return permissions.includes("agent:write") && permissions.includes("skill:read");
    }

    function appendBindingStrategyControls(agentId, binding, row) {
        const controls = element("div", {className: "tool-actions"});
        const mode = element("select", {className: "inline-select"});
        mode.setAttribute("aria-label", `设置 ${binding.name || binding.skillId} 的取版策略`);
        [
            ["FOLLOW_PUBLISHED", "跟随当前正式发布版本"],
            ["PINNED", "固定到历史发布版本"]
        ].forEach(([value, label]) => {
            const option = element("option", {text: label}); option.value = value; mode.append(option);
        });
        mode.value = binding.mode || "FOLLOW_PUBLISHED";
        const versions = element("select", {className: "inline-select"});
        versions.setAttribute("aria-label", "选择要固定的已发布技能版本");
        versions.append(element("option", {text: "正在加载可固定版本…"}));
        const save = element("button", {className: "button ghost", type: "button", text: "保存策略"});
        const hint = element("p", {className: "field-help"});
        const updateVisibility = () => {
            const pinned = mode.value === "PINNED";
            versions.disabled = !pinned;
            hint.textContent = pinned
                ? "固定版本不会随之后的发布或回滚变化。"
                : "后续新建 Run 将使用该技能当前的正式发布版本。";
        };
        updateVisibility(); mode.addEventListener("change", updateVisibility);
        controls.append(mode, versions, save); row.append(controls, hint);
        api.request(`/api/skills/${encodeURIComponent(binding.skillId)}/versions`).then((items) => {
            versions.replaceChildren();
            const published = (Array.isArray(items) ? items : []).filter((item) =>
                item.state === "CURRENT_PUBLISHED" || item.state === "PREVIOUSLY_PUBLISHED");
            if (!published.length) {
                const empty = element("option", {text: "没有可固定的已发布版本"}); empty.value = ""; versions.append(empty);
                return;
            }
            published.forEach((item) => {
                const option = element("option", {text: `v${item.versionNo} · ${item.state === "CURRENT_PUBLISHED" ? "当前正式" : "历史正式"}`});
                option.value = item.versionId; versions.append(option);
            });
            if (binding.pinnedVersionId) versions.value = binding.pinnedVersionId;
        }).catch((error) => {
            versions.replaceChildren();
            const unavailable = element("option", {text: "无法读取可固定版本"}); unavailable.value = ""; versions.append(unavailable);
            hint.textContent = `版本历史读取失败：${error.message}`;
        });
        save.addEventListener("click", async () => {
            const pinnedVersionId = mode.value === "PINNED" ? versions.value : null;
            if (mode.value === "PINNED" && !pinnedVersionId) {
                hint.textContent = "请先选择一个曾正式发布的版本。";
                return;
            }
            const session = sessionEpoch.capture();
            try {
                await withSubmitState(save, async () => {
                    await api.request(`/api/agents/${encodeURIComponent(agentId)}/skills/${encodeURIComponent(binding.skillId)}`, {
                        method: "PUT",
                        body: JSON.stringify({mode: mode.value, pinnedVersionId, expectedRevision: binding.revision})
                    });
                    if (!sessionEpoch.isCurrent(session) || state.selectedAgentId !== agentId) return;
                    await loadAgentSkillBindings(agentId, agentSkillRevision.completeWrite(), session);
                    setStatus($("globalStatus"), "技能取版策略已保存。", "success");
                });
            } catch (error) {
                if (sessionEpoch.isCurrent(session)) setStatus($("globalStatus"), error.message, "error");
            }
        });
    }

    async function bindAgentSkill(agentId, skillId, button) {
        if (!skillId) return;
        const session = sessionEpoch.capture();
        try {
            await withSubmitState(button, async () => {
                await api.request(`/api/agents/${encodeURIComponent(agentId)}/skills/${encodeURIComponent(skillId)}`, {
                    method: "PUT"
                });
                if (!sessionEpoch.isCurrent(session) || state.selectedAgentId !== agentId) return;
                await loadAgentSkillBindings(agentId, agentSkillRevision.completeWrite(), session);
                setStatus($("globalStatus"), "技能已绑定到当前 Agent。", "success");
            });
        } catch (error) {
            if (sessionEpoch.isCurrent(session)) setStatus($("globalStatus"), error.message, "error");
        }
    }

    async function unbindAgentSkill(agentId, binding, button) {
        if (!window.confirm(`确认解除当前 Agent 与技能“${binding.name || binding.skillId}”的绑定吗？`)) return;
        const session = sessionEpoch.capture();
        try {
            await withSubmitState(button, async () => {
                await api.request(`/api/agents/${encodeURIComponent(agentId)}/skills/${encodeURIComponent(binding.skillId)}`, {
                    method: "DELETE"
                });
                if (!sessionEpoch.isCurrent(session) || state.selectedAgentId !== agentId) return;
                await loadAgentSkillBindings(agentId, agentSkillRevision.completeWrite(), session);
                setStatus($("globalStatus"), "技能绑定已解除。", "success");
            });
        } catch (error) {
            if (sessionEpoch.isCurrent(session)) setStatus($("globalStatus"), error.message, "error");
        }
    }

    async function revokeToolGrant(agent, tool, button) {
        if (!window.confirm(`确认解除 Agent“${agent.name || agent.id}”与 Tool“${tool.name || tool.id}”的关联吗？`)) {
            return;
        }
        const operationSession = sessionEpoch.capture();
        agentDetailRevision.invalidate();
        toolLoadRevision.invalidate();
        try {
            await withSubmitState(button, async () => {
                await api.request(core.buildToolGrantDeletePath(tool.id, agent.id), {method: "DELETE"});
                if (!sessionEpoch.isCurrent(operationSession)) return;
                const toolRevision = toolLoadRevision.completeWrite();
                const reloadRevokedAgent = core.shouldReloadRevokedAgent(state.selectedAgentId, agent.id);
                const [agentReloaded, toolsReloaded] = await Promise.all([
                    reloadRevokedAgent
                        ? selectAgent(agent.id, agentDetailRevision.completeWrite(), operationSession)
                        : Promise.resolve(true),
                    loadTools(toolRevision, operationSession)
                ]);
                if (!agentReloaded || !toolsReloaded || !sessionEpoch.isCurrent(operationSession)) return;
                setStatus($("globalStatus"), `已解除 Agent“${agent.name || agent.id}”与 Tool“${tool.name || tool.id}”的关联。`, "success");
            });
        } catch (error) {
            if (!sessionEpoch.isCurrent(operationSession)) return;
            setStatus($("globalStatus"), error.message, "error");
        }
    }

    function modelConfigDisplayName(modelConfigId) {
        const config = state.modelConfigs.find((item) => item.id === modelConfigId);
        if (!config) return modelConfigId || "未配置";
        return `${config.displayName || config.id} · ${config.modelName || "未配置模型"}`;
    }

    function updateAgentModelOptions(selectedId = $("agentModelConfigId")?.value || "") {
        const select = $("agentModelConfigId");
        if (!select) return;
        select.replaceChildren();
        const placeholder = element("option", {text: "请选择已启用的模型配置"});
        placeholder.value = "";
        select.append(placeholder);
        state.modelConfigs.forEach((config) => {
            const option = element("option", {
                text: `${config.displayName || config.id} · ${config.modelName || "未配置模型"}${config.enabled ? "" : "（已停用）"}`
            });
            option.value = config.id;
            option.disabled = !config.enabled;
            select.append(option);
        });
        if (selectedId && state.modelConfigs.some((config) => config.id === selectedId)) {
            select.value = selectedId;
        } else if (state.modelConfigs.some((config) => config.enabled)) {
            select.value = state.modelConfigs.find((config) => config.enabled).id;
        }
    }

    function editAgent(agent) {
        $("agentDetailPanel")?.setAttribute("hidden", "");
        $("agentFormPanel")?.removeAttribute("hidden");
        state.editingAgentId = agent.id;
        $("agentName").value = agent.name || "";
        $("systemPrompt").value = agent.systemPrompt || "";
        $("agentEnabled").checked = agent.enabled === true;
        updateAgentModelOptions(agent.modelProviderId || "");
        $("agentFormEyebrow").textContent = "编辑";
        $("agentFormTitle").textContent = "更新 Agent";
        $("createAgentBtn").textContent = "保存修改";
        $("cancelAgentEditBtn").hidden = false;
        setStatus($("agentFormStatus"), `正在编辑“${agent.name || agent.id}”。`, "neutral");
        $("agentName").focus();
    }

    function resetAgentForm() {
        state.editingAgentId = "";
        const form = $("agentForm");
        if (!form) return;
        form.reset();
        $("agentEnabled").checked = true;
        updateAgentModelOptions();
        $("agentFormEyebrow").textContent = "新建";
        $("agentFormTitle").textContent = "创建 Agent";
        $("createAgentBtn").textContent = "创建 Agent";
        $("cancelAgentEditBtn").hidden = true;
        setStatus($("agentFormStatus"));
        if (state.selectedAgentId) {
            $("agentDetailPanel")?.removeAttribute("hidden");
            $("agentFormPanel")?.setAttribute("hidden", "");
        }
    }

    function startAgentCreate() {
        resetAgentForm();
        $("agentDetailPanel")?.setAttribute("hidden", "");
        $("agentFormPanel")?.removeAttribute("hidden");
        $("agentName")?.focus();
    }

    async function createAgent() {
        const modelConfigSelect = $("agentModelConfigId");
        const payload = {
            name: $("agentName").value.trim(),
            systemPrompt: $("systemPrompt").value.trim()
        };
        if (modelConfigSelect) {
            payload.modelConfigId = modelConfigSelect.value;
            payload.enabled = $("agentEnabled").checked;
        } else {
            // v1 仍允许输入名称；服务端只会在当前租户唯一匹配已启用配置时接受它。
            payload.modelName = $("agentModelName").value.trim();
        }
        if (!payload.name || !payload.systemPrompt || !(payload.modelConfigId || payload.modelName)) {
            setStatus($("agentFormStatus"), "请完整填写 Agent 信息。", "error");
            return;
        }
        const editingId = state.editingAgentId;
        const path = editingId ? `/api/agents/${encodeURIComponent(editingId)}` : "/api/agents";
        const method = editingId ? "PUT" : "POST";
        try {
            await withSubmitState($("createAgentBtn"), async () => {
                const saved = await api.request(path, {method, body: JSON.stringify(payload)});
                state.selectedAgentId = saved.id || editingId || "";
                await loadAgents();
                if (modelConfigSelect) resetAgentForm();
                setStatus($("agentFormStatus"), editingId
                    ? `Agent“${saved.name || payload.name}”已更新。`
                    : `Agent“${saved.name || payload.name}”已创建。`, "success");
            });
        } catch (error) {
            setStatus($("agentFormStatus"), error.message, "error");
        }
    }

    async function deleteAgent(agent, button) {
        if (!window.confirm(`确认删除 Agent“${agent.name || agent.id}”吗？已有运行或会话历史时服务端会拒绝删除。`)) {
            return;
        }
        try {
            await withSubmitState(button, async () => {
                await api.request(`/api/agents/${encodeURIComponent(agent.id)}`, {method: "DELETE"});
                if (state.editingAgentId === agent.id) resetAgentForm();
                state.selectedAgentId = "";
                state.selectedAgent = null;
                await loadAgents();
                setStatus($("globalStatus"), `Agent“${agent.name || agent.id}”已删除。`, "success");
            });
        } catch (error) {
            setStatus($("globalStatus"), error.message, "error");
        }
    }

    async function loadModelConfigs(
        revision = modelConfigLoadRevision.issue(),
        session = sessionEpoch.capture()
    ) {
        const modelConfigs = await api.request("/api/model-configs");
        if (!sessionEpoch.isCurrent(session) || !modelConfigLoadRevision.isCurrent(revision)) {
            return false;
        }
        state.modelConfigsLoadError = "";
        state.modelConfigs = Array.isArray(modelConfigs) ? modelConfigs : [];
        if (!state.modelConfigs.some((config) => config.id === state.selectedModelConfigId)) {
            state.selectedModelConfigId = state.modelConfigs[0]?.id || "";
        }
        if (state.editingModelConfigId
                && !state.modelConfigs.some((config) => config.id === state.editingModelConfigId)) {
            resetModelConfigForm();
        }
        renderModelConfigs();
        updateAgentModelOptions();
        updateOverview();
        if (state.selectedModelConfigId) {
            await selectModelConfig(state.selectedModelConfigId, undefined, session);
        } else {
            state.selectedModelConfig = null;
            renderMessage($("modelConfigDetail"), "选择模型配置查看详情。");
        }
        return true;
    }

    async function selectModelConfig(
        modelConfigId,
        revision = modelConfigDetailRevision.issue(),
        session = sessionEpoch.capture()
    ) {
        state.selectedModelConfigId = modelConfigId;
        renderModelConfigs();
        try {
            const config = await api.request(`/api/model-configs/${encodeURIComponent(modelConfigId)}`);
            if (!sessionEpoch.isCurrent(session)
                    || !modelConfigDetailRevision.isCurrent(revision)
                    || state.selectedModelConfigId !== modelConfigId) {
                return false;
            }
            state.selectedModelConfig = config;
            renderModelConfigDetail(config);
            return true;
        } catch (error) {
            if (!sessionEpoch.isCurrent(session)
                    || !modelConfigDetailRevision.isCurrent(revision)
                    || state.selectedModelConfigId !== modelConfigId) {
                return false;
            }
            state.selectedModelConfig = null;
            renderMessage($("modelConfigDetail"), error.message, true);
            return false;
        }
    }

    function renderModelConfigs() {
        const container = $("modelConfigList");
        if (!container) return;
        container.replaceChildren();
        if (!state.modelConfigs.length) {
            container.append(emptyState("暂无模型配置，可在右侧创建。"));
            return;
        }
        state.modelConfigs.forEach((config) => {
            const button = element("button", {className: "resource-item", type: "button"});
            button.classList.toggle("active", config.id === state.selectedModelConfigId);
            button.append(element("strong", {text: config.displayName || "未命名模型配置"}));
            button.append(element("span", {
                text: `${providerLabel(config.providerType)} · ${config.modelName || "未配置模型"} · ${config.enabled ? "已启用" : "已停用"}`
            }));
            button.addEventListener("click", () => selectModelConfig(config.id));
            container.append(button);
        });
    }

    function renderModelConfigDetail(config) {
        const container = $("modelConfigDetail");
        if (!container) return;
        const heading = element("div", {className: "panel-heading"});
        const titleGroup = element("div");
        titleGroup.append(element("p", {className: "eyebrow", text: "模型配置详情"}));
        titleGroup.append(element("h2", {text: config.displayName || "未命名模型配置"}));
        const enabledBadge = element("span", {
            className: "status-badge",
            text: config.enabled ? "已启用" : "已停用"
        });
        enabledBadge.dataset.tone = config.enabled ? "success" : "neutral";
        heading.append(titleGroup, enabledBadge);
        const details = definitionList([
            ["ID", config.id],
            ["Provider", providerLabel(config.providerType)],
            ["基础地址", config.baseUrl],
            ["默认模型", config.modelName],
            ["状态", config.enabled ? "已启用" : "已停用"],
            ["凭据管理", "已加密保存；仅支持轮换，不支持回显"]
        ]);
        const actions = element("div", {className: "tool-actions"});
        const testButton = element("button", {className: "button ghost", type: "button", text: "测试连接"});
        testButton.addEventListener("click", () => {
            if (typeof testSavedModelConfigConnection === "function") {
                testSavedModelConfigConnection(config, testButton);
            }
        });
        const editButton = element("button", {className: "button", type: "button", text: "编辑"});
        editButton.addEventListener("click", () => editModelConfig(config));
        const deleteButton = element("button", {className: "button danger", type: "button", text: "删除"});
        deleteButton.addEventListener("click", () => deleteModelConfig(config, deleteButton));
        actions.append(testButton, editButton, deleteButton);
        if (isMultiPage && currentPage === "modelConfigsPage") {
            // 标题、状态与操作保持同一阅读及键盘顺序，旧版继续使用原有详情布局。
            titleGroup.append(enabledBadge);
            heading.append(actions);
            container.replaceChildren(heading, details);
        } else {
            container.replaceChildren(heading, details, actions);
        }
    }

    function editModelConfig(config) {
        state.editingModelConfigId = config.id;
        state.editingModelConfigOrigin = {
            providerType: config.providerType || "OPENAI_COMPATIBLE",
            baseUrl: config.baseUrl || ""
        };
        $("modelConfigDisplayName").value = config.displayName || "";
        $("modelConfigProviderType").value = config.providerType || "OPENAI_COMPATIBLE";
        $("modelConfigBaseUrl").value = config.baseUrl || "";
        $("modelConfigModelName").value = config.modelName || "";
        $("modelConfigApiKey").value = "";
        $("modelConfigApiKey").required = false;
        $("modelConfigApiKeyHelp").textContent = "留空保留当前 API Key；填写新值将轮换密钥，现有密钥不会回显。";
        $("modelConfigEnabled").checked = config.enabled === true;
        setModelCatalogItems([]);
        setStatus($("modelConnectivityStatus"));
        updateDiscoverModelCatalogButton();
        $("modelConfigFormEyebrow").textContent = "编辑";
        $("modelConfigFormTitle").textContent = "更新模型配置";
        $("saveModelConfigBtn").textContent = "保存修改";
        $("cancelModelConfigEditBtn").hidden = false;
        setStatus($("modelConfigFormStatus"), `正在编辑“${config.displayName || config.id}”。`, "neutral");
        $("modelConfigDisplayName").focus();
    }

    function resetModelConfigForm() {
        state.editingModelConfigId = "";
        state.editingModelConfigOrigin = null;
        const form = $("modelConfigForm");
        if (!form) return;
        form.reset();
        $("modelConfigProviderType").value = "OPENAI_COMPATIBLE";
        $("modelConfigEnabled").checked = true;
        $("modelConfigApiKey").value = "";
        $("modelConfigApiKey").required = true;
        $("modelConfigApiKeyHelp").textContent = "创建时必填。平台仅加密保存，不会在详情、列表或编辑表单中回显。";
        setModelCatalogItems([]);
        setStatus($("modelConnectivityStatus"));
        updateDiscoverModelCatalogButton();
        $("modelConfigFormEyebrow").textContent = "新建";
        $("modelConfigFormTitle").textContent = "创建模型配置";
        $("saveModelConfigBtn").textContent = "创建模型配置";
        $("cancelModelConfigEditBtn").hidden = true;
        setStatus($("modelConfigFormStatus"));
    }

    function modelCatalogCanUseSavedCredential() {
        const origin = state.editingModelConfigOrigin;
        return Boolean(state.editingModelConfigId && origin
            && $("modelConfigProviderType").value === origin.providerType
            && $("modelConfigBaseUrl").value.trim() === origin.baseUrl);
    }

    function updateDiscoverModelCatalogButton() {
        const button = $("discoverModelNamesBtn");
        const testButton = $("testModelConfigBtn");
        const hasRequiredConnection = Boolean($("modelConfigProviderType")?.value && $("modelConfigBaseUrl")?.value.trim());
        const hasDraftCredential = Boolean($("modelConfigApiKey")?.value.trim());
        const canUseSavedCredential = modelCatalogCanUseSavedCredential();
        const disabled = !hasRequiredConnection || (!hasDraftCredential && !canUseSavedCredential);
        if (button) {
            button.disabled = disabled;
            button.textContent = canUseSavedCredential && !hasDraftCredential ? "使用已保存凭据获取模型列表" : "获取模型列表";
        }
        if (testButton) {
            testButton.disabled = disabled;
            testButton.textContent = canUseSavedCredential && !hasDraftCredential ? "使用已保存凭据测试连接" : "测试连接";
        }
    }

    function setModelCatalogItems(items) {
        state.modelCatalogItems = Array.isArray(items) ? [...new Set(items.filter((item) => typeof item === "string" && item.trim()))]
            .sort((first, second) => first.localeCompare(second)) : [];
        const options = $("modelCatalogOptions");
        if (!options) return;
        options.replaceChildren(...state.modelCatalogItems.map((item) => element("option", {value: item})));
    }

    async function discoverModelCatalog() {
        const providerType = $("modelConfigProviderType").value;
        const baseUrl = $("modelConfigBaseUrl").value.trim();
        const apiKey = $("modelConfigApiKey").value;
        const canUseSavedCredential = modelCatalogCanUseSavedCredential() && !apiKey.trim();
        if (!providerType || !baseUrl || (!apiKey.trim() && !canUseSavedCredential)) {
            setStatus($("modelCatalogStatus"), "请先填写 Provider、服务地址和 API Key；仅未改动地址的已保存配置可使用原凭据。", "error");
            updateDiscoverModelCatalogButton();
            return;
        }
        const revision = modelCatalogDiscoveryRevision.issue();
        const path = canUseSavedCredential
            ? `/api/model-configs/${encodeURIComponent(state.editingModelConfigId)}/discover-models`
            : "/api/model-configs/discover-models";
        const options = canUseSavedCredential ? {method: "POST"} : {
            method: "POST",
            body: JSON.stringify({providerType, baseUrl, apiKey})
        };
        try {
            await withSubmitState($("discoverModelNamesBtn"), async () => {
                setStatus($("modelCatalogStatus"), "正在从模型服务获取目录…", "neutral");
                const response = await api.request(path, options);
                if (!modelCatalogDiscoveryRevision.isCurrent(revision)) return;
                setModelCatalogItems(response?.items);
                const message = state.modelCatalogItems.length
                    ? `已获取 ${state.modelCatalogItems.length} 个模型名称，可搜索选择或继续手动填写。`
                    : "模型服务未返回可用模型名称，可继续手动填写。";
                setStatus($("modelCatalogStatus"), message, state.modelCatalogItems.length ? "success" : "neutral");
            });
        } catch (error) {
            if (!modelCatalogDiscoveryRevision.isCurrent(revision)) return;
            setStatus($("modelCatalogStatus"), `${error.message} 可继续手动填写模型名称。`, "error");
        } finally {
            updateDiscoverModelCatalogButton();
        }
    }

    async function submitModelConfig() {
        const payload = {
            providerType: $("modelConfigProviderType").value,
            displayName: $("modelConfigDisplayName").value.trim(),
            baseUrl: $("modelConfigBaseUrl").value.trim(),
            modelName: $("modelConfigModelName").value.trim(),
            enabled: $("modelConfigEnabled").checked
        };
        if (!payload.providerType || !payload.displayName || !payload.baseUrl || !payload.modelName) {
            setStatus($("modelConfigFormStatus"), "请完整填写模型配置信息。", "error");
            return;
        }
        const editingId = state.editingModelConfigId;
        const apiKey = $("modelConfigApiKey").value;
        if (!editingId && !apiKey.trim()) {
            setStatus($("modelConfigFormStatus"), "创建模型配置时必须填写 API Key。", "error");
            return;
        }
        if (apiKey) payload.apiKey = apiKey;
        const path = editingId
            ? `/api/model-configs/${encodeURIComponent(editingId)}`
            : "/api/model-configs";
        const method = editingId ? "PUT" : "POST";
        try {
            await withSubmitState($("saveModelConfigBtn"), async () => {
                const saved = await api.request(path, {method, body: JSON.stringify(payload)});
                const message = editingId
                    ? `模型配置“${saved.displayName || payload.displayName}”已更新。`
                    : `模型配置“${saved.displayName || payload.displayName}”已创建。`;
                state.selectedModelConfigId = saved.id || editingId || "";
                resetModelConfigForm();
                const revision = modelConfigLoadRevision.completeWrite();
                const reloaded = await loadModelConfigs(revision);
                if (reloaded) setStatus($("modelConfigFormStatus"), message, "success");
            });
        } catch (error) {
            setStatus($("modelConfigFormStatus"), error.message, "error");
        }
    }

    async function deleteModelConfig(config, button) {
        if (!window.confirm(`确认删除模型配置“${config.displayName || config.id}”吗？仍被 Agent 引用时服务端会拒绝删除。`)) {
            return;
        }
        try {
            await withSubmitState(button, async () => {
                await api.request(`/api/model-configs/${encodeURIComponent(config.id)}`, {method: "DELETE"});
                if (state.editingModelConfigId === config.id) resetModelConfigForm();
                state.selectedModelConfigId = "";
                state.selectedModelConfig = null;
                const revision = modelConfigLoadRevision.completeWrite();
                const reloaded = await loadModelConfigs(revision);
                if (reloaded) setStatus($("globalStatus"), `模型配置“${config.displayName || config.id}”已删除。`, "success");
            });
        } catch (error) {
            setStatus($("globalStatus"), error.message, "error");
        }
    }

    function providerLabel(providerType) {
        if (providerType === "DASHSCOPE_NATIVE") return "DashScope Native";
        if (providerType === "OPENAI_COMPATIBLE") return "OpenAI Compatible";
        return providerType || "未知 Provider";
    }

    async function loadTools(revision = toolLoadRevision.issue(), session = sessionEpoch.capture()) {
        const tools = await api.request("/api/tools");
        if (!sessionEpoch.isCurrent(session) || !toolLoadRevision.isCurrent(revision)) {
            return false;
        }
        state.toolsLoadError = "";
        state.tools = Array.isArray(tools) ? tools : [];
        if (!state.tools.some((tool) => tool.id === state.selectedToolId)) {
            state.selectedToolId = state.tools[0]?.id || "";
        }
        if (state.editingToolId && !state.tools.some((tool) => tool.id === state.editingToolId)) {
            resetToolForm();
        }
        renderTools();
        const selectedTool = state.tools.find((tool) => tool.id === state.selectedToolId);
        if (selectedTool) renderToolDetail(selectedTool);
        showToolWorkspace(selectedTool ? "detail" : "definition");
        if (state.selectedAgent?.id === state.selectedAgentId) {
            renderAgentDetail(state.selectedAgent);
        }
        updateToolOptions();
        updateDebugToolOptions();
        updateOverview();
        return true;
    }

    async function loadLocalExamples(
        revision = localExampleLoadRevision.issue(),
        throwOnError = false,
        session = sessionEpoch.capture()
    ) {
        try {
            const examples = await api.request("/api/tools/local-examples");
            if (!sessionEpoch.isCurrent(session) || !localExampleLoadRevision.isCurrent(revision)) {
                return false;
            }
            state.localExamplesLoadError = "";
            state.localExamples = Array.isArray(examples) ? examples : [];
            renderTools();
            return true;
        } catch (error) {
            if (!sessionEpoch.isCurrent(session) || !localExampleLoadRevision.isCurrent(revision)) {
                return false;
            }
            state.localExamplesLoadError = error.message || "加载失败";
            state.localExamples = [];
            renderTools();
            if ($("localExampleSection")) $("localExampleSection").hidden = true;
            setStatus($("globalStatus"), `内置 LOCAL 示例目录加载失败：${error.message}`, "error");
            if (throwOnError) {
                throw error;
            }
            return false;
        }
    }

    async function loadProjectToolCatalog(session = sessionEpoch.capture()) {
        const section = $("projectToolCatalogSection");
        if (!section) return false;
        section.hidden = true;
        try {
            const cap = await api.request("/api/projects/capabilities", {
                headers: {"X-CM-Agent-Local-Project": "1"}
            });
            if (!sessionEpoch.isCurrent(session)) return false;
            const available = Boolean(cap?.enabled && cap?.conversations);
            section.hidden = !available;
            if (available) {
                const button = $("installProjectToolsBtn");
                if (button) {
                    button.disabled = Boolean(state.projectToolsInstalling || state.projectToolsInstallUnknown);
                    if (!state.projectToolsInstallUnknown) button.textContent = "登记固定项目工具目录";
                }
            }
            return available;
        } catch (error) {
            if (!sessionEpoch.isCurrent(session)) return false;
            // 未开放本机项目或无 project:read 权限时静默隐藏该区域，避免误导普通租户。
            section.hidden = true;
            return false;
        }
    }

    async function installProjectToolCatalog() {
        const button = $("installProjectToolsBtn");
        const status = $("projectToolCatalogStatus");
        if (!button || state.projectToolsInstalling || state.projectToolsInstallUnknown) return;
        const session = sessionEpoch.capture();
        state.projectToolsInstalling = true;
        button.disabled = true;
        setStatus(status, "正在登记固定项目工具目录；只登记定义，不向 Agent 自动授权。", "neutral");
        try {
            await api.request("/api/projects/tools", {
                method: "POST",
                headers: {"X-CM-Agent-Local-Project": "1"}
            });
            if (!sessionEpoch.isCurrent(session)) return;
            button.textContent = "固定项目工具目录已登记";
            setStatus(status, "固定项目工具目录已登记；新建项目会话时仍只为所选 Agent 补齐缺失授权。", "success");
            await loadTools(undefined, session).catch(() => {});
        } catch (error) {
            if (!sessionEpoch.isCurrent(session)) return;
            if ([400, 403, 404, 409].includes(error.status)) {
                button.disabled = false;
                setStatus(status, `${error.message} 请核对权限或服务配置后重试。`, "error");
            } else {
                // 网络未知时不自动重放登记，避免重复写入或误判已知失败。
                state.projectToolsInstallUnknown = true;
                button.disabled = true;
                setStatus(status, `${error.message} 登记结果尚未确认，请刷新页面并核对工具列表，不会自动重复提交。`, "error");
            }
        } finally {
            if (sessionEpoch.isCurrent(session)) state.projectToolsInstalling = false;
        }
    }

    function renderLocalExamples() {
        const section = $("localExampleSection");
        const container = $("toolList");
        if (!section || !container) return;
        // 内置示例与普通 Tool 共用左侧资源列表；右侧不再为示例保留独立工作区。
        section.hidden = true;
        container.querySelectorAll(".local-example-card").forEach((card) => card.remove());
        state.localExamples.forEach((example) => {
            // installed 表示与模板完全一致；实际存在但已修改的工具也不能重复安装。
            const registeredTool = state.tools.find((tool) => tool.id === example.toolId);
            const card = element("article", {className: "tool-card local-example-card"});
            const item = element("div", {className: "resource-item"});
            item.classList.toggle("active", registeredTool?.id === state.selectedToolId);
            item.append(element("strong", {text: `${registeredTool?.name || example.name}（内置工具）`}));
            item.append(element("span", {text: registeredTool?.description || example.description}));
            item.append(element("span", {
                className: registeredTool?.runtimeReady ? "runtime-ready" : "runtime-unavailable",
                text: registeredTool
                    ? `${registeredTool.riskLevel} · ${registeredTool.enabled ? "已启用" : "已停用"} · ${registeredTool.runtimeReady ? "运行时已就绪" : "未注册执行器"}`
                    : (example.installed ? "已添加，请刷新工具列表" : "尚未添加")
            }));
            card.append(item);
            const button = element("button", {
                className: "button",
                type: "button",
                text: registeredTool ? "查看详情" : (example.installed ? "已添加" : "添加示例工具")
            });
            button.disabled = !registeredTool && example.installed;
            button.addEventListener("click", () => {
                if (!registeredTool) {
                    installLocalExample(example, button);
                    return;
                }
                state.selectedToolId = registeredTool.id;
                renderTools();
                $("grantToolSelect").value = registeredTool.id;
                $("debugToolSelect").value = registeredTool.id;
                renderToolDetail(registeredTool);
                showToolWorkspace("detail");
            });
            card.append(button);
            container.append(card);
        });
    }

    async function installLocalExample(example, button) {
        if (!localExampleInstallLock.tryAcquire(example.key)) {
            return;
        }
        let installRevision = localExampleInstallRevision.issue(example.key);
        const installSession = sessionEpoch.capture();
        localExampleLoadRevision.invalidate();
        try {
            await withSubmitState(button, async () => {
                const installed = await api.request(core.buildLocalExampleInstallPath(example.key), {
                    method: "POST"
                });
                if (!sessionEpoch.isCurrent(installSession)) return;
                state.selectedToolId = installed.toolId;
                const reloadRevision = localExampleLoadRevision.completeWrite();
                installRevision = localExampleInstallRevision.completeWrite(example.key);
                await Promise.all([
                    loadLocalExamples(reloadRevision, true, installSession),
                    loadTools(undefined, installSession)
                ]);
                if (!sessionEpoch.isCurrent(installSession)
                        || !localExampleInstallRevision.isCurrent(example.key, installRevision)) {
                    return;
                }
                $("debugToolSelect").value = installed.toolId;
                $("debugInput").value = core.formatJsonInput(installed.sampleInput);
                showToolWorkspace("debug");
                $("debugInput").focus();
                setStatus($("globalStatus"), `示例“${installed.name}”已安装，可调用调试。`, "success");
            });
        } catch (error) {
            if (!sessionEpoch.isCurrent(installSession)) return;
            setStatus($("globalStatus"), error.message, "error");
        } finally {
            if (sessionEpoch.isCurrent(installSession)
                    && localExampleInstallRevision.isCurrent(example.key, installRevision)) {
                localExampleInstallRevision.invalidate(example.key);
            }
            localExampleInstallLock.release(example.key);
        }
    }

    function renderTools() {
        const container = $("toolList");
        if (!container) return;
        container.replaceChildren();
        if (!state.tools.length && !state.localExamples.length) {
            container.append(emptyState(state.toolsLoadError
                ? `工具列表加载失败：${state.toolsLoadError}`
                : "暂无 Tool，可点击注册 Tool 添加。"));
        }
        state.tools.forEach((tool) => {
            if (state.localExamples.some((example) => example.toolId === tool.id)) return;
            const card = element("article", {className: "tool-card"});
            const item = element("button", {className: "resource-item", type: "button"});
            item.classList.toggle("active", tool.id === state.selectedToolId);
            item.append(element("strong", {text: tool.name || "未命名 Tool"}));
            item.append(element("span", {text: `${tool.type || "未知类型"} · ${tool.riskLevel || "未知风险"} · ${tool.enabled ? "已启用" : "已停用"}`}));
            item.append(element("span", {text: `Endpoint：${tool.endpoint || tool.httpConfig?.urlTemplate || "—"}`}));
            item.append(element("span", {text: `MCP：${tool.mcpPublished ? "已发布" : "未发布"}`}));
            if (tool.type === "LOCAL") {
                item.append(element("span", {
                    className: tool.runtimeReady ? "runtime-ready" : "runtime-unavailable",
                    text: tool.runtimeReady ? "运行时已就绪" : "未注册执行器"
                }));
            }
            item.addEventListener("click", () => {
                state.selectedToolId = tool.id;
                renderTools();
                $("grantToolSelect").value = tool.id;
                $("debugToolSelect").value = tool.id;
                renderToolDetail(tool);
                showToolWorkspace("detail");
            });
            card.append(item);
            const actions = element("div", {className: "tool-actions"});
            const editButton = element("button", {
                className: "button ghost",
                type: "button",
                text: "编辑"
            });
            editButton.addEventListener("click", () => beginToolEdit(tool));
            actions.append(editButton);
            const grantButton = element("button", {className: "button ghost", type: "button", text: "授权"});
            grantButton.addEventListener("click", () => {
                state.selectedToolId = tool.id;
                $("grantToolSelect").value = tool.id;
                showToolWorkspace("grant");
            });
            actions.append(grantButton);
            if (tool.type === "HTTP" || tool.type === "LOCAL") {
                const publicationButton = element("button", {
                    className: tool.mcpPublished ? "button ghost" : "button",
                    type: "button",
                    text: tool.mcpPublished ? "取消 MCP 发布" : "发布为 MCP Tool"
                });
                publicationButton.addEventListener("click", () => {
                    const action = tool.mcpPublished ? unpublishMcpTool : publishMcpTool;
                    action(tool, publicationButton);
                });
                actions.append(publicationButton);
                if (tool.runtimeReady === true && (core.canDebugTool(tool, "") || tool.riskLevel === "HIGH")) {
                    const debugButton = element("button", {
                        className: "button ghost",
                        type: "button",
                        text: "调用/调试"
                    });
                    debugButton.addEventListener("click", () => {
                        state.selectedToolId = tool.id;
                        $("debugToolSelect").value = tool.id;
                        showToolWorkspace("debug");
                        $("debugInput").focus();
                    });
                    actions.append(debugButton);
                }
            }
            const deleteButton = element("button", {
                className: "button ghost",
                type: "button",
                text: "删除"
            });
            deleteButton.addEventListener("click", () => deleteTool(tool, deleteButton));
            actions.append(deleteButton);
            card.append(actions);
            container.append(card);
        });
        // 每次重绘普通 Tool 后都恢复内置示例，避免选择 Tool 时把示例卡片一并清空。
        renderLocalExamples();
    }

    function nextParameterId() {
        const randomId = typeof window.crypto?.randomUUID === "function"
            ? window.crypto.randomUUID().replaceAll("-", "")
            : `${Date.now()}${Math.random().toString(16).slice(2)}`;
        return `param_${randomId.slice(0, 24)}`;
    }

    function addLabeledParameterControl(grid, labelText, control, wide = false) {
        const wrapper = element("div", {className: wide ? "parameter-wide" : ""});
        const label = element("label", {text: labelText});
        label.append(control);
        wrapper.append(label);
        grid.append(wrapper);
        return wrapper;
    }

    function addHttpParameter(definition = {}, parentCard = null, refresh = true) {
        const node = element("section", {className: "parameter-tree-node"});
        const card = element("section", {className: "parameter-card"});
        card.dataset.parameterId = definition.id || nextParameterId();
        node.dataset.parentId = parentCard?.dataset.parameterId || "";
        card._parameterMetadata = Object.fromEntries([
            "enumValues", "minLength", "maxLength", "minimum", "maximum",
            "minItems", "maxItems", "uniqueItems"
        ].filter((key) => definition[key] !== undefined && definition[key] !== null)
                .map((key) => [key, definition[key]]));

        const header = element("div", {className: "parameter-card-header"});
        const titleGroup = element("div", {className: "parameter-title-group"});
        const title = element("strong", {text: definition.name || "新参数"});
        const hierarchyBadge = element("span", {className: "parameter-hierarchy-badge", text: "顶层参数"});
        titleGroup.append(title, hierarchyBadge);
        const headerActions = element("div", {className: "parameter-card-actions"});
        const addChildButton = element("button", {className: "text-button parameter-add-child", type: "button", text: "＋ 添加子参数"});
        const removeButton = element("button", {className: "text-button", type: "button", text: "删除"});
        headerActions.append(addChildButton, removeButton);
        header.append(titleGroup, headerActions);

        const grid = element("div", {className: "parameter-grid"});
        const nameInput = element("input");
        nameInput.type = "text";
        nameInput.maxLength = 160;
        nameInput.placeholder = "例如 orderId";
        nameInput.value = definition.name || "";
        nameInput.dataset.parameterField = "name";
        const typeSelect = element("select");
        typeSelect.dataset.parameterField = "dataType";
        ["STRING", "INTEGER", "NUMBER", "BOOLEAN", "OBJECT", "ARRAY"]
            .forEach((value) => typeSelect.append(option(value, value)));
        typeSelect.value = definition.dataType || "STRING";
        typeSelect.dataset.previousValue = typeSelect.value;
        const locationSelect = element("select");
        locationSelect.dataset.parameterField = "requestLocation";
        locationSelect.append(option("", "继承父参数"));
        ["PATH", "QUERY", "HEADER", "BODY", "BODY_ROOT"]
            .forEach((value) => locationSelect.append(option(value, value)));
        locationSelect.value = definition.requestLocation || "";
        const descriptionInput = element("input");
        descriptionInput.type = "text";
        descriptionInput.maxLength = 500;
        descriptionInput.placeholder = "说明该参数的业务含义";
        descriptionInput.value = definition.description || "";
        descriptionInput.dataset.parameterField = "description";
        const defaultInput = element("input");
        defaultInput.type = "text";
        defaultInput.placeholder = "可选，填写 JSON 值，如 20、false 或 \"OPEN\"";
        defaultInput.value = definition.defaultValue === undefined || definition.defaultValue === null
            ? "" : JSON.stringify(definition.defaultValue);
        defaultInput.dataset.parameterField = "defaultValueText";
        const exampleInput = element("input");
        exampleInput.type = "text";
        exampleInput.placeholder = "可选，填写 JSON 示例值";
        exampleInput.value = definition.exampleValue === undefined || definition.exampleValue === null
            ? "" : JSON.stringify(definition.exampleValue);
        exampleInput.dataset.parameterField = "exampleValueText";

        addLabeledParameterControl(grid, "字段名称", nameInput);
        addLabeledParameterControl(grid, "数据类型", typeSelect);
        const locationWrapper = addLabeledParameterControl(grid, "请求位置", locationSelect);
        locationWrapper.classList.add("parameter-location-field");
        addLabeledParameterControl(grid, "参数说明", descriptionInput, true);
        addLabeledParameterControl(grid, "默认值", defaultInput);
        addLabeledParameterControl(grid, "示例值", exampleInput);

        const requiredLabel = element("label", {className: "parameter-required"});
        const requiredInput = element("input");
        requiredInput.type = "checkbox";
        requiredInput.checked = definition.required === true;
        requiredInput.dataset.parameterField = "required";
        requiredLabel.append(requiredInput, document.createTextNode("调用时必填"));
        const idText = element("p", {className: "parameter-id", text: `ID：${card.dataset.parameterId}`});
        card.append(header, grid, requiredLabel, idText);
        const children = element("div", {className: "parameter-children"});
        node.append(card, children);
        if (parentCard) {
            parameterChildrenContainer(parentCard).append(node);
        } else {
            $("httpParameterList").append(node);
        }

        removeButton.addEventListener("click", () => removeHttpParameter(card));
        addChildButton.addEventListener("click", () => addHttpParameterChild(card));
        typeSelect.addEventListener("change", () => {
            if (parameterChildNodes(card).length && typeSelect.value !== typeSelect.dataset.previousValue) {
                typeSelect.value = typeSelect.dataset.previousValue;
                setStatus($("toolFormStatus"), "该参数已有子参数，请先删除子参数再修改数据类型。", "error");
                return;
            }
            typeSelect.dataset.previousValue = typeSelect.value;
            syncHttpParameterCards();
        });
        nameInput.addEventListener("input", () => {
            title.textContent = nameInput.value.trim() || (nameInput.disabled ? "数组元素" : "新参数");
        });
        if (refresh) {
            syncHttpParameterCards();
            updateHttpParameterCount();
        }
        return card;
    }

    function addHttpParameterChild(parentCard) {
        const parentType = parameterControl(parentCard, "dataType").value;
        if (parentType !== "OBJECT" && parentType !== "ARRAY") return;
        if (parentType === "ARRAY" && parameterChildNodes(parentCard).length) return;
        addHttpParameter({
            parentId: parentCard.dataset.parameterId,
            name: parentType === "ARRAY" ? "" : "",
            dataType: "STRING",
            requestLocation: null,
            required: false
        }, parentCard);
    }

    function renderHttpParameterTree(definitions) {
        clearHttpParameters();
        const parameters = Array.isArray(definitions) ? definitions : [];
        const childrenByParent = new Map();
        for (const parameter of parameters) {
            const parentId = parameter.parentId || "";
            if (!childrenByParent.has(parentId)) childrenByParent.set(parentId, []);
            childrenByParent.get(parentId).push(parameter);
        }
        const visited = new Set();
        function appendBranch(definition, parentCard) {
            if (visited.has(definition.id)) return;
            visited.add(definition.id);
            const card = addHttpParameter(definition, parentCard, false);
            (childrenByParent.get(definition.id) || []).forEach((child) => appendBranch(child, card));
        }
        (childrenByParent.get("") || []).forEach((root) => appendBranch(root, null));
        syncHttpParameterCards();
        updateHttpParameterCount();
    }

    function parameterCards() {
        return Array.from($("httpParameterList").querySelectorAll(".parameter-card"));
    }

    function parameterControl(card, field) {
        return card.querySelector(`[data-parameter-field="${field}"]`);
    }

    function parameterNode(card) {
        return card.closest(".parameter-tree-node");
    }

    function parameterChildrenContainer(card) {
        return Array.from(parameterNode(card).children)
            .find((child) => child.classList.contains("parameter-children"));
    }

    function parameterChildNodes(card) {
        return Array.from(parameterChildrenContainer(card).children)
            .filter((child) => child.classList.contains("parameter-tree-node"));
    }

    function parameterDepth(card) {
        let depth = 0;
        let node = parameterNode(card);
        while (node?.dataset.parentId) {
            depth += 1;
            node = node.parentElement?.closest(".parameter-tree-node");
        }
        return depth;
    }

    function syncHttpParameterCards() {
        const cards = parameterCards();
        const byId = new Map(cards.map((card) => [card.dataset.parameterId, card]));
        for (const card of cards) {
            const parentId = parameterNode(card).dataset.parentId;
            const parent = byId.get(parentId);
            const name = parameterControl(card, "name");
            const location = parameterControl(card, "requestLocation");
            const required = parameterControl(card, "required");
            const defaultValue = parameterControl(card, "defaultValueText");
            const type = parameterControl(card, "dataType").value;
            const addChildButton = card.querySelector(".parameter-add-child");
            const locationField = card.querySelector(".parameter-location-field");
            if (!parent) {
                name.disabled = false;
                locationField.hidden = false;
                location.disabled = false;
                if (!location.value) location.value = "QUERY";
                required.disabled = false;
            } else {
                location.value = "";
                location.disabled = true;
                locationField.hidden = true;
                if (parameterControl(parent, "dataType").value === "ARRAY") {
                    name.value = "";
                    name.disabled = true;
                    required.checked = false;
                    required.disabled = true;
                    defaultValue.value = "";
                    defaultValue.disabled = true;
                } else {
                    name.disabled = false;
                    required.disabled = false;
                    defaultValue.disabled = false;
                }
            }
            if (!parent) defaultValue.disabled = false;
            const childCount = parameterChildNodes(card).length;
            addChildButton.hidden = type !== "OBJECT" && type !== "ARRAY";
            addChildButton.disabled = type === "ARRAY" && childCount > 0;
            addChildButton.textContent = type === "ARRAY"
                ? childCount ? "已有数组元素" : "＋ 添加数组元素"
                : "＋ 添加子参数";
            const depth = parameterDepth(card);
            parameterNode(card).style.setProperty("--parameter-depth", String(depth));
            card.querySelector(".parameter-hierarchy-badge").textContent = !parent
                ? "顶层参数"
                : parameterControl(parent, "dataType").value === "ARRAY" ? "数组元素" : `第 ${depth + 1} 层`;
            card.querySelector(".parameter-card-header strong").textContent = name.value.trim()
                || (name.disabled ? "数组元素" : "新参数");
        }
    }

    function removeHttpParameter(card) {
        const node = parameterNode(card);
        const descendants = node.querySelectorAll(".parameter-tree-node").length;
        if (descendants && !window.confirm("删除父参数会同时删除全部子参数，是否继续？")) return;
        node.remove();
        syncHttpParameterCards();
        updateHttpParameterCount();
    }

    function clearHttpParameters() {
        $("httpParameterList").querySelectorAll(".parameter-tree-node").forEach((node) => node.remove());
        updateHttpParameterCount();
    }

    function updateHttpParameterCount() {
        const count = parameterCards().length;
        $("httpParameterCount").textContent = `${count} 个参数`;
        $("httpParameterEmpty").hidden = count > 0;
    }

    function collectHttpParameters() {
        const parameters = [];
        function visit(node, parentId) {
            const card = Array.from(node.children)
                .find((child) => child.classList.contains("parameter-card"));
            const value = {...card._parameterMetadata};
            ["name", "dataType", "requestLocation", "description", "defaultValueText", "exampleValueText"]
                .forEach((field) => { value[field] = parameterControl(card, field).value; });
            value.id = card.dataset.parameterId;
            value.parentId = parentId;
            value.required = parameterControl(card, "required").checked;
            parameters.push(value);
            parameterChildNodes(card).forEach((child) => visit(child, value.id));
        }
        Array.from($("httpParameterList").children)
            .filter((child) => child.classList.contains("parameter-tree-node"))
            .forEach((root) => visit(root, ""));
        return parameters;
    }

    function beginToolEdit(tool) {
        showToolWorkspace("definition");
        state.editingToolId = tool.id;
        state.selectedToolId = tool.id;
        $("toolName").value = tool.name || "";
        $("toolDescription").value = tool.description || "";
        $("toolType").value = tool.type || "LOCAL";
        $("toolRiskLevel").value = tool.riskLevel || "LOW";
        $("toolEnabled").checked = tool.enabled !== false;
        $("toolMcpPublished").checked = tool.mcpPublished === true;
        $("toolType").disabled = true;
        $("toolName").disabled = tool.type === "LOCAL";
        if (tool.type === "HTTP") {
            const config = tool.httpConfig || {};
            $("httpMethod").value = config.method || "GET";
            $("httpUrlTemplate").value = config.urlTemplate || "";
            $("httpSecretHeaders").value = formatStoredJson(config.secretHeaders, "{}");
            $("httpTimeoutMillis").value = String(config.timeoutMillis || 1000);
            clearHttpParameters();
            renderHttpParameterTree(config.parameters);
        }
        $("toolFormEyebrow").textContent = "编辑";
        $("toolFormTitle").textContent = `编辑 Tool“${tool.name || tool.id}”`;
        $("createToolBtn").textContent = "保存修改";
        $("cancelToolEditBtn").hidden = false;
        toggleHttpConfigFields();
        renderTools();
        setStatus($("toolFormStatus"), "类型不可修改；LOCAL Tool 名称也保持锁定。");
        $("toolForm").closest("article").scrollIntoView({behavior: "smooth", block: "start"});
        $("toolDescription").focus();
    }

    function resetToolForm(clearStatus = true) {
        state.editingToolId = "";
        $("toolForm").reset();
        clearHttpParameters();
        $("httpParameterEditor").hidden = false;
        $("toolType").disabled = false;
        $("toolName").disabled = false;
        $("toolFormEyebrow").textContent = "新建";
        $("toolFormTitle").textContent = "注册 Tool";
        $("createToolBtn").textContent = "注册 Tool";
        $("cancelToolEditBtn").hidden = true;
        toggleHttpConfigFields();
        if (clearStatus) setStatus($("toolFormStatus"));
        if (currentPage === "toolsPage" && state.selectedToolId) {
            showToolWorkspace("detail");
        }
    }

    /** 从工具页主操作进入注册阶段；保留左侧选中项，便于取消后继续查看详情。 */
    function startToolCreate() {
        resetToolForm();
        showToolWorkspace("definition");
        $("toolName").focus();
    }

    function fillHttpToolExample() {
        const hasUserConfig = $("httpUrlTemplate").value.trim()
            || parameterCards().length > 0
            || $("httpSecretHeaders").value.trim() !== "{}"
            || $("httpTimeoutMillis").value !== "1000";
        if (hasUserConfig && !window.confirm("填入示例会覆盖当前 HTTP 配置，是否继续？")) return;

        $("httpMethod").value = HTTP_TOOL_FORM_EXAMPLE.method;
        $("httpUrlTemplate").value = HTTP_TOOL_FORM_EXAMPLE.urlTemplate;
        $("httpParameterEditor").hidden = false;
        renderHttpParameterTree(HTTP_TOOL_FORM_EXAMPLE.parameters);
        $("httpSecretHeaders").value = core.formatJsonInput(HTTP_TOOL_FORM_EXAMPLE.secretHeaders);
        $("httpTimeoutMillis").value = String(HTTP_TOOL_FORM_EXAMPLE.timeoutMillis);
        setStatus(
            $("toolFormStatus"),
            "示例已填入表单，提交前请替换为已加入白名单的业务域名和已配置的 Secret 引用。"
        );
        $("httpUrlTemplate").focus();
    }

    function formatStoredJson(value, fallback) {
        if (value === null || value === undefined || value === "") return fallback;
        if (typeof value !== "string") return core.formatJsonInput(value);
        try {
            return core.formatJsonInput(JSON.parse(value));
        } catch {
            return value;
        }
    }

    async function submitTool() {
        const rawFormFields = {
            name: $("toolName").value.trim(),
            description: $("toolDescription").value.trim(),
            type: $("toolType").value,
            riskLevel: $("toolRiskLevel").value,
            enabled: $("toolEnabled").checked,
            mcpPublished: $("toolMcpPublished").checked,
            method: $("httpMethod").value,
            urlTemplate: $("httpUrlTemplate").value,
            parameters: collectHttpParameters(),
            secretHeadersText: $("httpSecretHeaders").value,
            timeoutMillis: $("httpTimeoutMillis").value
        };
        const editingTool = state.tools.find((tool) => tool.id === state.editingToolId);
        if (state.editingToolId && !editingTool) {
            setStatus($("toolFormStatus"), "待编辑 Tool 已不可用，请刷新后重试。", "error");
            return;
        }
        let payload;
        try {
            payload = core.buildToolFormPayload(editingTool, rawFormFields);
        } catch (error) {
            setStatus($("toolFormStatus"), error.message, "error");
            return;
        }
        if (!payload.name || !payload.description) {
            setStatus($("toolFormStatus"), "请完整填写 Tool 信息。", "error");
            return;
        }
        const operationSession = sessionEpoch.capture();
        toolLoadRevision.invalidate();
        try {
            await withSubmitState($("createToolBtn"), async () => {
                const saved = await api.request(
                    editingTool ? core.buildToolUpdatePath(editingTool.id) : "/api/tools",
                    {method: editingTool ? "PUT" : "POST", body: JSON.stringify(payload)}
                );
                if (!sessionEpoch.isCurrent(operationSession)) return;
                const resetSavedEdit = !editingTool
                    || core.shouldResetSavedToolForm(state.editingToolId, editingTool.id);
                if (resetSavedEdit) {
                    state.selectedToolId = saved.id || editingTool?.id || "";
                }
                const successText = editingTool
                    ? `Tool“${saved.name || payload.name}”已更新。`
                    : `Tool“${saved.name || payload.name}”已注册。`;
                if (resetSavedEdit) resetToolForm(false);
                const reloadRevision = toolLoadRevision.completeWrite();
                const toolsReloaded = await loadTools(reloadRevision, operationSession);
                if (!toolsReloaded || !sessionEpoch.isCurrent(operationSession)) return;
                setStatus($("toolFormStatus"), successText, "success");
            });
        } catch (error) {
            if (!sessionEpoch.isCurrent(operationSession)) return;
            setStatus($("toolFormStatus"), error.message, "error");
        }
    }

    async function deleteTool(tool, button) {
        if (!window.confirm(`确认删除 Tool“${tool.name || tool.id}”吗？此操作不可撤销。`)) {
            return;
        }
        const operationSession = sessionEpoch.capture();
        toolLoadRevision.invalidate();
        try {
            await withSubmitState(button, async () => {
                await api.request(core.buildToolDeletePath(tool.id), {method: "DELETE"});
                if (!sessionEpoch.isCurrent(operationSession)) return;
                if (state.editingToolId === tool.id) resetToolForm();
                const reloadRevision = toolLoadRevision.completeWrite();
                const toolsReloaded = await loadTools(reloadRevision, operationSession);
                if (!toolsReloaded || !sessionEpoch.isCurrent(operationSession)) return;
                setStatus($("globalStatus"), `Tool“${tool.name || tool.id}”已删除。`, "success");
            });
        } catch (error) {
            if (!sessionEpoch.isCurrent(operationSession)) return;
            const message = core.isToolDeleteConflict(error)
                ? `Tool“${tool.name || tool.id}”仍被 Agent 使用，请先到 Agent 详情解除关联。`
                : error.message;
            setStatus($("globalStatus"), message, "error");
        }
    }

    async function grantTool() {
        const toolId = $("grantToolSelect").value;
        const agentId = $("grantAgentSelect").value;
        if (!toolId || !agentId) {
            setStatus($("grantFormStatus"), "请选择 Tool 和 Agent。", "error");
            return;
        }
        const operationSession = sessionEpoch.capture();
        agentDetailRevision.invalidate();
        try {
            await withSubmitState($("grantToolBtn"), async () => {
                await api.request(`/api/tools/${encodeURIComponent(toolId)}/grants`, {
                    method: "POST",
                    body: JSON.stringify({agentId})
                });
                if (!sessionEpoch.isCurrent(operationSession)) return;
                setStatus($("grantFormStatus"), "授权已生效。", "success");
                if (agentId === state.selectedAgentId) {
                    await selectAgent(agentId, agentDetailRevision.completeWrite(), operationSession);
                }
            });
        } catch (error) {
            if (!sessionEpoch.isCurrent(operationSession)) return;
            setStatus($("grantFormStatus"), error.message, "error");
        }
    }

    function updateAgentOptions() {
        [$("grantAgentSelect"), $("runAgentSelect"), $("chatAgentSelect")].filter(Boolean).forEach((select) => {
            select.replaceChildren();
            if (unifiedChat() && select.id === "chatAgentSelect") {
                const available = state.agents.filter(agent => agent.enabled !== false);
                select.append(option("", available.length ? "请选择 Agent" : "暂无可用 Agent"),
                    ...available.map(agent => option(agent.id, agent.name || agent.id)));
                select.value = state.selectedAgentId;
                select.disabled = !available.length;
                if (state.chatProject?.source === "local" && select.value && typeof refreshChatProjectAgentTools === "function") {
                    void refreshChatProjectAgentTools(select.value);
                }
                return;
            }
            if (!state.agents.length) {
                select.append(option("", "暂无 Agent"));
                select.disabled = true;
                return;
            }
            select.disabled = false;
            state.agents.forEach((agent) => select.append(option(agent.id, agent.name || agent.id)));
            select.value = state.selectedAgentId || state.agents[0].id;
        });
    }

    function updateToolOptions() {
        const select = $("grantToolSelect");
        if (!select) return;
        select.replaceChildren();
        if (!state.tools.length) {
            select.append(option("", "暂无 Tool"));
            select.disabled = true;
            return;
        }
        select.disabled = false;
        state.tools.forEach((tool) => select.append(option(tool.id, tool.name || tool.id)));
        select.value = state.selectedToolId || state.tools[0].id;
    }

    function updateDebugToolOptions() {
        const select = $("debugToolSelect");
        if (!select) return;
        const debugTools = state.tools.filter((tool) => tool.runtimeReady === true
            && (tool.type === "HTTP" || tool.type === "LOCAL"));
        select.replaceChildren();
        if (!debugTools.length) {
            select.append(option("", "暂无可调试 Tool"));
            select.disabled = true;
            return;
        }
        select.disabled = false;
        debugTools.forEach((tool) => select.append(option(tool.id, `${tool.name || tool.id} · ${tool.type}`)));
        select.value = debugTools.some((tool) => tool.id === state.selectedToolId)
            ? state.selectedToolId : debugTools[0].id;
    }

    function toggleHttpConfigFields() {
        if (!$("toolType")) return;
        const isHttp = $("toolType").value === "HTTP";
        const isLocalEdit = Boolean(state.editingToolId) && $("toolType").value === "LOCAL";
        const supportsMcp = isHttp || isLocalEdit;
        $("httpConfigFields").hidden = !isHttp;
        $("toolEnabledField").hidden = !state.editingToolId;
        $("mcpPublicationField").hidden = !supportsMcp;
        // LOCAL 发布需经专用接口校验执行器；编辑表单只回显状态，不能切换发布状态。
        $("toolMcpPublished").disabled = !isHttp;
        if (isLocalEdit) {
            $("toolMcpPublished").checked = Boolean(state.tools.find((tool) => tool.id === state.editingToolId)?.mcpPublished);
        }
        $("localMcpPublicationHelp")?.toggleAttribute("hidden", !isLocalEdit);
        if (!supportsMcp) $("toolMcpPublished").checked = false;
        ["httpUrlTemplate", "httpSecretHeaders", "httpTimeoutMillis"].forEach((id) => {
            $(id).required = isHttp;
        });
    }

    function publishMcpTool(tool, publicationButton) {
        return changeMcpPublication(tool, publicationButton, "PUT", "已发布为 MCP Tool。");
    }

    function unpublishMcpTool(tool, publicationButton) {
        return changeMcpPublication(tool, publicationButton, "DELETE", "已取消 MCP 发布。");
    }

    async function changeMcpPublication(tool, publicationButton, method, successText) {
        if (!toolPublicationLock.tryAcquire(tool.id)) {
            return;
        }
        const originalText = publicationButton.textContent;
        publicationButton.disabled = true;
        publicationButton.textContent = "处理中…";
        toolLoadRevision.invalidate();
        let operationError = null;
        try {
            await api.request(`/api/tools/${encodeURIComponent(tool.id)}/mcp-publication`, {method});
        } catch (error) {
            operationError = error;
            setStatus($("globalStatus"), error.message, "error");
        } finally {
            try {
                const reloadRevision = toolLoadRevision.completeWrite();
                await loadTools(reloadRevision);
                if (!operationError) {
                    setStatus($("globalStatus"), `Tool“${tool.name || tool.id}”${successText}`, "success");
                }
            } catch (reloadError) {
                setStatus($("globalStatus"), reloadError.message, "error");
            } finally {
                toolPublicationLock.release(tool.id);
                publicationButton.disabled = false;
                publicationButton.textContent = originalText;
            }
        }
    }

    async function debugTool() {
        const tool = state.tools.find((item) => item.id === $("debugToolSelect").value);
        const confirmedToolName = $("debugConfirmedToolName").value;
        if (!tool) {
            setStatus($("debugFormStatus"), "请选择可调试的 Tool。", "error");
            return;
        }
        if (!core.canDebugTool(tool, confirmedToolName)) {
            const message = tool.runtimeReady !== true
                ? "该 Tool 尚未就绪，未注册执行器或运行配置不可用。"
                : tool.riskLevel === "HIGH"
                    ? "HIGH 风险 Tool 的确认名称必须与 Tool 名称完全一致。"
                    : "该 Tool 类型不支持调试。";
            setStatus($("debugFormStatus"), message, "error");
            return;
        }
        let input;
        try {
            input = core.parseJsonField($("debugInput").value, "调试输入");
        } catch (error) {
            setStatus($("debugFormStatus"), error.message, "error");
            return;
        }
        try {
            await withSubmitState($("debugToolBtn"), async () => {
                const result = await api.request(`/api/tools/${encodeURIComponent(tool.id)}/debug`, {
                    method: "POST",
                    body: JSON.stringify({input, confirmedToolName: tool.riskLevel === "HIGH" ? confirmedToolName : null})
                });
                renderDebugResult(result);
                setStatus(
                    $("debugFormStatus"),
                    result?.success ? "调试完成。" : core.formatToolDebugFailure(result),
                    result?.success ? "success" : "error"
                );
            });
        } catch (error) {
            setStatus($("debugFormStatus"), error.message, "error");
        }
    }

    function renderDebugResult(result) {
        const container = $("debugResult");
        const statusText = result?.success ? "成功" : "失败";
        container.replaceChildren(definitionList([
            ["状态", statusText],
            ["HTTP 状态", result?.statusCode],
            ["耗时", result?.durationMillis === null || result?.durationMillis === undefined ? "—" : `${result.durationMillis} ms`],
            ["输出", result?.output],
            ["错误原因", result?.errorMessage],
            ["错误码", result?.errorCode],
            ["错误编号", result?.errorId]
        ]));
    }

    function updateOverview() {
        if (!$("overviewAgentCount")) return;
        updateOverviewOnboarding();
        $("overviewAgentCount").textContent = state.agentsLoadError ? "加载失败" : String(state.agents.length);
        $("overviewToolCount").textContent = state.toolsLoadError ? "加载失败" : String(state.tools.length);
        const latestRun = state.runs[0];
        const meta = core.statusMeta(latestRun?.status);
        $("overviewRunStatus").textContent = state.runsLoadError ? "加载失败" : (latestRun ? meta.label : "暂无");
        $("overviewRunTime").textContent = state.runsLoadError
            ? "请稍后刷新重试"
            : (latestRun ? core.formatDateTime(latestRun.startedAt) : (state.agents.length ? "暂无运行记录" : (state.agentsLoadError ? "Agent 列表加载失败" : "尚无 Agent")));
        if ($("overviewRunMetrics")) {
            if (state.runsLoadError) {
                $("overviewRunMetrics").textContent = "加载失败";
                if ($("overviewTokenSummary")) $("overviewTokenSummary").textContent = "请稍后刷新重试";
            } else {
                const summary = typeof core.summarizeRunMetrics === "function" ? core.summarizeRunMetrics(state.runs) : null;
                if (!summary || !summary.count) {
                    $("overviewRunMetrics").textContent = "暂无";
                    if ($("overviewTokenSummary")) $("overviewTokenSummary").textContent = "暂无耗时与 Token 统计";
                } else {
                    const avgText = summary.avgDurationMillis !== null && typeof core.formatDuration === "function"
                        ? ` · 均耗 ${core.formatDuration(summary.avgDurationMillis)}`
                        : "";
                    $("overviewRunMetrics").textContent = `${summary.successRateText}${avgText}`;
                    if ($("overviewTokenSummary")) {
                        $("overviewTokenSummary").textContent = summary.hasTokenData
                            ? `近 ${summary.count} 次累计 ${summary.totalTokens.toLocaleString("zh-CN")} Tokens`
                            : `近 ${summary.count} 次运行（模型未返回 Token 统计）`;
                    }
                }
            }
        }
        const container = $("overviewRuns");
        container.replaceChildren();
        if (!state.runs.length) {
            container.append(emptyState(state.runsLoadError
                ? `运行记录加载失败：${state.runsLoadError}`
                : (state.agentsLoadError
                    ? `Agent 列表加载失败：${state.agentsLoadError}`
                    : (state.agents.length ? "当前 Agent 暂无运行记录。" : "选择或创建 Agent 后查看运行记录。"))));
            return;
        }
        state.runs.slice(0, 5).forEach((run) => {
            const row = element("button", {className: "overview-run", type: "button"});
            const agent = state.agents.find((item) => item.id === run.agentId);
            row.append(element("strong", {text: agent?.name || "Agent"}));
            row.append(statusBadge(run.status));
            row.append(element("span", {text: core.formatDateTime(run.startedAt)}));
            row.addEventListener("click", () => {
                if (isMultiPage) {
                    const query = new URLSearchParams();
                    if (run.agentId) query.set("agentId", run.agentId);
                    if (run.id) query.set("runId", run.id);
                    const suffix = query.toString() ? `?${query.toString()}` : "";
                    loadMultiPage(`${multiPagePaths.runsPage}${suffix}`).catch(reportPageNavigationError);
                    return;
                }
                navigate("runsPage");
                loadRunDetail(run.id);
            });
            container.append(row);
        });
    }

    /** 渲染已选 Tool 的只读摘要；危险操作仍通过既有表单和服务端权限校验执行。 */
    function renderToolDetail(tool) {
        const container = $("toolDetail");
        if (!container) return;
        const heading = element("div", {className: "panel-heading"});
        const titleGroup = element("div");
        titleGroup.append(
            element("p", {className: "eyebrow", text: "Tool 详情"}),
            element("h2", {text: tool.name || "未命名 Tool"})
        );
        heading.append(titleGroup);
        const details = definitionList([
            ["类型", tool.type || "—"], ["风险级别", tool.riskLevel || "—"], ["状态", tool.enabled ? "已启用" : "已停用"],
            ["MCP 发布", tool.mcpPublished ? "已发布" : "未发布"], ["运行时", tool.runtimeReady ? "已就绪" : "未就绪"]
        ]);
        const actions = element("div", {className: "tool-actions"});
        const editButton = element("button", {className: "button", type: "button", text: "编辑"});
        editButton.addEventListener("click", () => beginToolEdit(tool));
        const grantButton = element("button", {className: "button ghost", type: "button", text: "授权"});
        grantButton.addEventListener("click", () => showToolWorkspace("grant"));
        actions.append(editButton, grantButton);
        if (tool.type === "HTTP" || tool.type === "LOCAL") {
            const publicationButton = element("button", {
                className: "button ghost",
                type: "button",
                text: tool.mcpPublished ? "取消 MCP 发布" : "发布为 MCP Tool"
            });
            publicationButton.addEventListener("click", () => {
                const action = tool.mcpPublished ? unpublishMcpTool : publishMcpTool;
                action(tool, publicationButton);
            });
            actions.append(publicationButton);
        }
        if (tool.runtimeReady === true && (core.canDebugTool(tool, "") || tool.riskLevel === "HIGH")) {
            const debugButton = element("button", {className: "button ghost", type: "button", text: "调用/调试"});
            debugButton.addEventListener("click", () => showToolWorkspace("debug"));
            actions.append(debugButton);
        }
        container.replaceChildren(heading, details, actions);
    }

    /** 右侧工作区一次只展示 Tool 生命周期中的一个阶段，减少定义、授权和调试的决策干扰。 */
    function showToolWorkspace(stage) {
        $("toolDetailPanel")?.toggleAttribute("hidden", stage !== "detail");
        $("toolForm")?.closest("article")?.toggleAttribute("hidden", stage !== "definition");
        $("grantForm")?.closest("article")?.toggleAttribute("hidden", stage !== "grant");
        $("debugToolForm")?.closest("article")?.toggleAttribute("hidden", stage !== "debug");
    }

    /**
     * 按当前租户真实可用资源更新首次成功路径。
     * Agent 创建必须绑定已启用模型配置，不能仅因页面加载顺序而把用户带到无法提交的表单；
     * 已具备前置条件的管理员仍可直接进入创建或调试，不会被强制完成引导。
     */
    function updateOverviewOnboarding() {
        const primaryAction = $("overviewPrimaryAction");
        if (!primaryAction) return;
        const hasModelConfig = state.modelConfigs.length > 0;
        const hasEnabledModelConfig = state.modelConfigs.some((config) => config.enabled);
        const hasAgent = state.agents.length > 0;
        const title = $("overviewPrimaryActionTitle");
        const description = $("overviewPrimaryActionDescription");
        const hint = $("overviewOnboardingHint");
        const steps = $("overviewOnboardingSteps");

        primaryAction.href = hasEnabledModelConfig ? multiPagePaths.agentsPage : multiPagePaths.modelConfigsPage;
        title.textContent = hasEnabledModelConfig ? "创建 Agent" : (hasModelConfig ? "启用模型配置" : "配置首个模型");
        description.textContent = hasEnabledModelConfig
            ? "选择已启用模型，配置提示词与可用工具"
            : (hasModelConfig ? "启用至少一个模型配置后即可创建 Agent" : "添加 Provider、地址与默认模型");
        hint.hidden = hasAgent;
        steps.hidden = hasAgent;
        steps.querySelectorAll("li").forEach((step) => {
            const current = step.dataset.step === "model"
                ? !hasEnabledModelConfig
                : (step.dataset.step === "agent" ? hasEnabledModelConfig && !hasAgent : hasAgent);
            const complete = step.dataset.step === "model"
                ? hasEnabledModelConfig
                : (step.dataset.step === "agent" ? hasAgent : false);
            step.classList.toggle("is-complete", complete);
            step.toggleAttribute("aria-current", current);
        });
    }

    async function runAgent() {
        const agentId = $("runAgentSelect").value;
        const input = $("runInput").value.trim();
        if (!agentId || !input) {
            setStatus($("runFormStatus"), "请选择 Agent 并输入调试内容。", "error");
            return;
        }
        try {
            await withSubmitState($("runBtn"), async () => {
                state.selectedAgentId = agentId;
                state.selectedRunId = "";
                const conversationId = await ensureConversation(agentId);
                let result = null;
                let streamedOutput = "";
                renderStreamingRunDetail(input);
                setStatus($("runFormStatus"), "运行中，正在接收模型输出…", "neutral");
                await api.stream(`/api/agents/${encodeURIComponent(agentId)}/conversations/${encodeURIComponent(conversationId)}/messages/stream`, {
                    method: "POST",
                    body: JSON.stringify({input})
                }, (event) => {
                    if (event.type === "delta") {
                        const delta = String(event.data?.delta || "");
                        if (!delta) return;
                        streamedOutput += delta;
                        appendStreamingOutput(delta);
                        return;
                    }
                    if (event.type === "completed") {
                        result = event.data;
                        return;
                    }
                    if (event.type === "error") {
                        const code = event.data?.code ? `（错误码：${event.data.code}）` : "";
                        const errorId = event.data?.errorId ? `（错误编号：${event.data.errorId}）` : "";
                        throw new Error(`${event.data?.message || "运行失败"}${code}${errorId}`);
                    }
                });
                if (!result) throw new Error("运行未返回最终结果，请刷新运行记录确认状态。");
                const runResult = result.run || result;
                // 最终持久化结果是权威内容；用于兼容不支持增量的 Runtime，并校正可能被模型合并的文本块边界。
                if (String(runResult.output || "") !== streamedOutput) {
                    setStreamingOutput(String(runResult.output || ""));
                }
                await loadConversations(agentId);
                await loadRuns({append: false});
                if (runResult?.runId) await loadRunDetail(runResult.runId);
                const meta = core.statusMeta(runResult?.status);
                setStatus($("runFormStatus"), `运行已结束：${meta.label}。`, runResult?.status === "SUCCEEDED" ? "success" : "error");
            });
        } catch (error) {
            setStatus($("runFormStatus"), error.message, "error");
        }
    }

    async function ensureConversation(agentId) {
        if (unifiedChat()) return ensureUnifiedConversation(agentId);
        if (state.conversationAgentId !== agentId) {
            state.selectedConversationId = "";
            await loadConversations(agentId);
        }
        if (state.selectedConversationId) return state.selectedConversationId;
        const session = sessionEpoch.capture();
        const created = await api.request(`/api/agents/${encodeURIComponent(agentId)}/conversations`, {
            method: "POST",
            ...($("chatWorkspaceSummary") ? {body: JSON.stringify(workspaceChoice.payload())} : {})
        });
        if (!sessionEpoch.isCurrent(session) || state.selectedAgentId !== agentId) return "";
        state.selectedConversationId = created.id;
        await loadConversations(agentId);
        return created.id;
    }

    async function loadConversations(agentId) {
        if (!agentId) return;
        const session = sessionEpoch.capture();
        const revision = conversationLoadRevision.issue();
        const page = await api.request(`/api/agents/${encodeURIComponent(agentId)}/conversations?limit=50`);
        if (!sessionEpoch.isCurrent(session) || !conversationLoadRevision.isCurrent(revision)
                || state.selectedAgentId !== agentId) return;
        state.conversations = Array.isArray(page?.items) ? page.items : [];
        state.conversationAgentId = agentId;
        if (!state.conversations.some((item) => item.id === state.selectedConversationId)) {
            state.selectedConversationId = state.conversations[0]?.id || "";
        }
        const select = $("runConversationSelect");
        if (select) {
            select.replaceChildren();
            if (!state.conversations.length) {
                select.append(element("option", {text: "发送时自动创建", value: ""}));
            } else {
                state.conversations.forEach((conversation) => select.append(element("option", {
                    text: conversation.title || "新会话",
                    value: conversation.id
                })));
            }
            select.value = state.selectedConversationId;
        }
        renderChatConversations();
        if ($("chatWorkspaceSummary") && !state.selectedConversationId) await workspaceChoice.load(agentId, "");
    }

    async function createConversation() {
        const agentId = $("runAgentSelect")?.value;
        if (!agentId) return;
        const created = await api.request(`/api/agents/${encodeURIComponent(agentId)}/conversations`, {
            method: "POST"
        });
        state.selectedConversationId = created.id;
        await loadConversations(agentId);
        await loadConversationMessages(agentId, created.id);
        setStatus($("runFormStatus"), "新会话已创建。", "success");
    }

    async function loadConversationMessages(agentId, conversationId) {
        if (!conversationId || !$("runDetail")) return;
        const page = await api.request(`/api/agents/${encodeURIComponent(agentId)}/conversations/${encodeURIComponent(conversationId)}/messages?limit=200`);
        const container = $("runDetail");
        const messages = Array.isArray(page?.items) ? page.items : [];
        container.replaceChildren();
        if (!messages.length) {
            container.append(emptyState("当前会话还没有消息。"));
            return;
        }
        messages.forEach((message) => {
            const section = element("section", {className: "detail-section conversation-message"});
            section.append(element("h3", {text: message.role === "USER" ? "用户" : "Agent"}));
            (message.contentBlocks || []).forEach((block) => {
                if (block.type === "TEXT") {
                    const output = element("div", {className: "markdown-output"});
                    renderMarkdown(output, String(block.text || ""));
                    section.append(output);
                } else if (block.type === "THINKING") {
                    section.append(element("p", {
                        className: "run-copy-block",
                        text: `思考过程（模型提供）：${block.text || ""}`
                    }));
                } else {
                    section.append(element("p", {
                        className: "run-copy-block",
                        text: block.type === "TOOL_USE"
                            ? `工具调用：${block.toolName || "—"} · ${block.text || ""}`
                            : `工具结果：${block.status || "—"} · ${block.text || ""}`
                    }));
                }
            });
            container.append(section);
        });
    }

    /** V2 和 V3 聊天共享输入、阅读与核对逻辑。草稿和未确认发送快照只在页面内存保留。 */
    function createChatUxController({document, window, getKey, getEpoch}) {
        const drafts = new Map();
        const submissions = new Map();
        let messageKey = "", follow = true, composing = false, compositionCommit = false;
        let observer = null;
        let latestMessages = [];
        const node = id => document.getElementById(id);
        // 交互由中间的消息区与输入区承载。V3 的搜索在独立侧栏，聊天不能依赖旧版搜索框。
        const enabled = () => ["v2", "v3"].includes(document.body.dataset.consoleVersion)
            && Boolean(node("chatMessageList") && node("chatInput") && node("chatLatestBtn"));
        const nearBottom = () => {
            const list = node("chatMessageList");
            return !list || list.scrollHeight - list.clientHeight - list.scrollTop <= 48;
        };
        function showLatest() {
            const button = node("chatLatestBtn");
            if (button) button.hidden = follow;
        }
        function scroll(force = false) {
            if (!enabled()) return false;
            if (force) follow = true;
            const list = node("chatMessageList");
            if (follow && list) list.scrollTop = list.scrollHeight;
            showLatest();
            return true;
        }
        function captureReading() {
            if (!enabled()) return null;
            const list = node("chatMessageList");
            const same = messageKey === getKey();
            const top = list.getBoundingClientRect().top;
            const anchor = same && !follow ? [...list.querySelectorAll(".chat-message")]
                .find(article => article.getBoundingClientRect().bottom > top) : null;
            return {key: getKey(), follow: !same || follow, top: list.scrollTop,
                anchor: anchor?.dataset.messageKey, offset: anchor ? anchor.getBoundingClientRect().top - top : 0};
        }
        function restoreReading(snapshot) {
            if (!enabled() || !snapshot || snapshot.key !== getKey()) return;
            messageKey = snapshot.key;
            follow = snapshot.follow;
            const list = node("chatMessageList");
            if (!follow) {
                const anchor = [...list.querySelectorAll(".chat-message")]
                    .find(article => article.dataset.messageKey === snapshot.anchor);
                list.scrollTop = snapshot.top;
                if (anchor) list.scrollTop += anchor.getBoundingClientRect().top
                    - list.getBoundingClientRect().top - snapshot.offset;
            }
            scroll();
        }
        function resizeInput() {
            if (!enabled()) return;
            const input = node("chatInput");
            input.style.height = "0px";
            input.style.height = `${Math.min(144, Math.max(48, input.scrollHeight))}px`;
        }
        function rememberDraft() {
            if (enabled()) drafts.set(getKey(), node("chatInput").value);
        }
        function forgetDraft() {
            if (enabled()) drafts.delete(getKey());
        }
        function activate() {
            if (!enabled()) return;
            if (messageKey !== getKey()) {
                follow = true;
                latestMessages = [];
                showLatest();
            }
            node("chatInput").value = drafts.get(getKey()) || "";
            const status = node("chatFormStatus"), submission = submissions.get(getKey());
            if (status) {
                status.textContent = submission?.unknown
                    ? `${submission.message} 请核对本轮状态；未确认前不会再次发送。` : "";
                status.dataset.tone = submission?.unknown ? "error" : "neutral";
            }
            composing = compositionCommit = false;
            resizeInput();
        }
        function beginSubmission(input) {
            if (!enabled()) return;
            submissions.set(getKey(), {input, accepted: false, unknown: false,
                baseline: new Set(latestMessages.map(chatMessageIdentity))});
            drafts.set(getKey(), input);
        }
        function acceptSubmission() {
            if (!enabled()) return;
            const submission = submissions.get(getKey());
            if (submission) submission.accepted = true;
            if (submission?.unknown && node("chatFormStatus")) {
                node("chatFormStatus").textContent = "已核对：请求已写入，请查看本轮结果。";
                node("chatFormStatus").dataset.tone = "neutral";
            }
            submissions.delete(getKey());
            drafts.delete(getKey());
            node("chatInput").value = "";
            resizeInput();
        }
        function failSubmission(error) {
            if (!enabled()) return;
            const submission = submissions.get(getKey());
            if (!submission) return;
            // 网络断线和 5xx 无法证明写入未发生；保留输入并锁定，只接受 GET 查询确认已写入。
            const rejected = [400, 401, 403, 404, 405, 413, 422, 429].includes(error?.status);
            submission.unknown = !rejected;
            submission.message = error.message || "发送结果暂时无法确认。";
            if (rejected) submissions.delete(getKey());
            node("chatInput").value = submission.input;
            resizeInput();
        }
        function reconcile(messages) {
            if (!enabled()) return;
            const submission = submissions.get(getKey());
            // 活跃 Run 可能由另一浏览器发起，不能单凭它清除本页未确认输入；需读到本次新增用户消息。
            if (submission && messages.some(message => message.role === "USER"
                && !submission.baseline.has(chatMessageIdentity(message))
                && chatMessageText(message).trim() === submission.input.trim())) acceptSubmission();
            latestMessages = messages;
        }
        const isUnknown = () => enabled() && !!submissions.get(getKey())?.unknown;
        async function copyText(text, button, status) {
            const epoch = getEpoch(), key = getKey();
            button.disabled = true;
            try {
                if (!window.navigator.clipboard?.writeText) throw new Error("COPY_UNAVAILABLE");
                await window.navigator.clipboard.writeText(text);
                if (epoch === getEpoch() && key === getKey() && button.isConnected) {
                    status.textContent = "已复制";
                    status.dataset.tone = "success";
                }
            } catch {
                // 剪贴板拒绝属于本地可恢复失败，不展示原始异常或伪造服务端错误编号。
                if (epoch === getEpoch() && key === getKey() && button.isConnected) {
                    status.textContent = "浏览器未允许复制，请手动选择文本复制。";
                    status.dataset.tone = "error";
                }
            } finally {
                if (epoch === getEpoch() && button.isConnected) button.disabled = false;
            }
        }
        function bind() {
            observer?.disconnect();
            if (!enabled()) return;
            const list = node("chatMessageList"), input = node("chatInput");
            list.addEventListener("scroll", () => { follow = nearBottom(); showLatest(); });
            node("chatLatestBtn").addEventListener("click", () => scroll(true));
            input.addEventListener("input", () => { rememberDraft(); resizeInput(); });
            input.addEventListener("compositionstart", () => { composing = true; });
            input.addEventListener("compositionend", () => { composing = false; compositionCommit = true; });
            input.addEventListener("keyup", () => { compositionCommit = false; });
            input.addEventListener("blur", () => { composing = compositionCommit = false; });
            input.addEventListener("keydown", event => {
                if (!shouldSubmitChatInput(event, composing || compositionCommit, input.disabled, input.value)) return;
                event.preventDefault();
                node("chatForm").requestSubmit();
            });
            if (window.MutationObserver) {
                // 文件和执行过程异步挂载也只在跟随模式滚动；用户阅读旧内容时不主动改位置。
                observer = new window.MutationObserver(() => scroll());
                observer.observe(list, {childList: true, subtree: true, characterData: true});
            }
            resizeInput();
        }
        function reset() {
            observer?.disconnect();
            observer = null;
            drafts.clear(); submissions.clear(); latestMessages = [];
            messageKey = ""; follow = true; composing = compositionCommit = false;
        }
        return {enabled, bind, reset, scroll, captureReading, restoreReading, resizeInput,
            rememberDraft, forgetDraft, activate, beginSubmission, acceptSubmission, failSubmission, reconcile, isUnknown, copyText};
    }

    function shouldSubmitChatInput(event, composing, disabled, value) {
        return event.key === "Enter" && !event.shiftKey && !event.ctrlKey && !event.metaKey && !event.altKey
            && !event.repeat && !event.isComposing && event.keyCode !== 229 && !composing && !disabled && !!value.trim();
    }

    function chatMessageIdentity(message) {
        return String(message.messageId || message.id || `${message.role}:${message.runId}:${message.sequence}`);
    }

    function chatMessageText(message) {
        return (message.contentBlocks || []).filter(block => block.type === "TEXT").map(block => String(block.text || "")).join("\n\n");
    }

    function chatConversationGroups(conversations, query, now = new Date()) {
        const needle = query.trim().toLocaleLowerCase();
        const today = new Date(now.getFullYear(), now.getMonth(), now.getDate()).getTime();
        const yesterday = new Date(now.getFullYear(), now.getMonth(), now.getDate() - 1).getTime();
        const groups = new Map();
        conversations.filter(item => (item.title || "新会话").toLocaleLowerCase().includes(needle))
            .forEach(item => {
                const time = new Date(item.updatedAt).getTime();
                const label = time >= today ? "今天" : time >= yesterday ? "昨天" : "更早";
                if (!groups.has(label)) groups.set(label, []);
                groups.get(label).push(item);
            });
        return [...groups];
    }

    function formatWorkspaceBytes(bytes) {
        if (!Number.isFinite(bytes) || bytes < 0) return "";
        if (bytes >= 1024) {
            const kib = bytes / 1024;
            return `${Number.isInteger(kib) ? kib : kib.toFixed(1)} KiB`;
        }
        return `${bytes} B`;
    }

    const MAX_REFERENCED_PROJECT_PATHS = 8;

    function normalizeReferencedProjectPath(raw) {
        const value = String(raw || "").trim().replace(/^\/+/, "");
        if (!value || value.length > 1024 || value.includes("\\") || /[\u0000-\u001f\u007f]/.test(value)) return "";
        const segments = value.split("/");
        if (segments.length > 32 || segments.some(part => !part || part === "." || part === "..")) return "";
        return value;
    }

    function renderReferencedProjectPaths() {
        const bar = $("v3ReferencedFilesBar"), list = $("v3ReferencedFilesList");
        if (!bar || !list) return;
        const allowed = unifiedChat() && Boolean(state.chatProject) && !$("chatLocalClientDevice")?.value;
        const items = allowed ? state.referencedProjectPaths : [];
        bar.hidden = !items.length;
        list.replaceChildren();
        for (const path of items) {
            const chip = element("span", {className: "v3-referenced-file-chip"});
            chip.title = path;
            const text = element("span", {text: `@${path}`});
            const remove = element("button", {type: "button", text: "×"});
            remove.setAttribute("aria-label", `移除引用 ${path}`);
            remove.addEventListener("click", () => removeReferencedProjectPath(path));
            chip.append(text, remove);
            list.append(chip);
        }
    }

    function addReferencedProjectPath(rawPath) {
        if (!unifiedChat() || !state.chatProject) {
            return {ok: false, message: "仅项目会话支持引用项目文件到对话。"};
        }
        if ($("chatLocalClientDevice")?.value) {
            return {ok: false, message: "本轮已选择配对设备，请取消设备选择后再引用项目文件。"};
        }
        const normalized = normalizeReferencedProjectPath(rawPath);
        if (!normalized) {
            return {ok: false, message: "文件路径格式无效，无法引用到对话。"};
        }
        if (state.referencedProjectPaths.includes(normalized)) {
            renderReferencedProjectPaths();
            return {ok: true, added: false, duplicate: true};
        }
        if (state.referencedProjectPaths.length >= MAX_REFERENCED_PROJECT_PATHS) {
            const message = `单次最多引用 ${MAX_REFERENCED_PROJECT_PATHS} 个项目文件。`;
            setStatus($("chatFormStatus"), message, "error");
            return {ok: false, message};
        }
        state.referencedProjectPaths = [...state.referencedProjectPaths, normalized];
        renderReferencedProjectPaths();
        setStatus($("chatFormStatus"), `已引用 @${normalized}（仅提供路径定位提示，不预读正文）。`, "neutral");
        return {ok: true, added: true, duplicate: false};
    }

    function removeReferencedProjectPath(path) {
        state.referencedProjectPaths = state.referencedProjectPaths.filter(item => item !== path);
        renderReferencedProjectPaths();
    }

    function clearReferencedProjectPaths() {
        if (!state.referencedProjectPaths.length) {
            renderReferencedProjectPaths();
            return;
        }
        state.referencedProjectPaths = [];
        renderReferencedProjectPaths();
    }

    function syncWorkspaceFilesPreview(choice) {
        if (!unifiedChat()) return;
        if (!chatUsesWorkspace()) {
            window.CmAgentV3Chat?.setWorkspaceFiles?.(null, null);
            return;
        }
        const project = state.chatProject;
        const view = choice?.view, mode = view?.selection?.mode || "";
        const agentId = choice?.agent || "";
        const conversationId = choice?.conversation || "";
        const canPreview = Boolean(agentId) && !choice?.loading && !choice?.error && Boolean(view?.available)
            && mode !== "NONE"
            && (!project || mode === "SELECTED" || mode === "IMPORTED")
            && (mode !== "DEFAULT" || Boolean(choice?.catalog?.enabled))
            && (Boolean(conversationId) || mode === "DEFAULT" || mode === "SELECTED");
        if (!canPreview) {
            window.CmAgentV3Chat?.setWorkspaceFiles?.(null, null);
            return;
        }
        const workspaceId = view?.selection?.workspaceId || "";
        const sourceLabel = mode === "IMPORTED" ? "已导入快照"
            : mode === "SELECTED" ? "登记目录" : "默认配置";
        const endpoint = conversationId
            ? `/api/agents/${encodeURIComponent(agentId)}/conversations/${encodeURIComponent(conversationId)}/workspace`
            : `/api/agents/${encodeURIComponent(agentId)}/workspaces`;
        const baseParams = conversationId ? null : {mode, ...(workspaceId ? {workspaceId} : {})};
        const reloadToken = state.workspacePreviewReloadToken || 0;
        const projectKey = project ? `${project.source}:${project.id}` : "ordinary";
        const id = [projectKey, conversationId || "draft", agentId, mode, workspaceId, view.version ?? 0, reloadToken].join(":");
        const session = sessionEpoch.capture();
        const headers = project ? window.CmAgentV3ConversationNavigation.headersFor(project) : {};
        window.CmAgentV3Chat?.setWorkspaceFiles?.({
            id,
            source: "workspace",
            endpoint,
            baseParams,
            sourceLabel,
            name: view.displayName || ""
        }, {
            request: api.request,
            headers,
            valid: () => sessionEpoch.isCurrent(session)
                && (state.chatProject ? `${state.chatProject.source}:${state.chatProject.id}` : "ordinary") === projectKey
                && chatWorkspaceAgent() === agentId && (state.selectedConversationId || "") === conversationId
        });
    }

    function renderExtraReferenceBar(project, choice, workspaceState, pairedDeviceActive) {
        const bar = $("v3ExtraReferenceBar"), wrap = $("v3ExtraReferenceChip");
        if (!bar || !wrap || typeof element !== "function") return;
        const view = choice?.view;
        const mode = view?.selection?.mode || "";
        const attached = mode === "SELECTED" || mode === "IMPORTED";
        const show = Boolean(unifiedChat() && project && !choice?.loading
            && (attached || workspaceState === "unavailable"));
        bar.hidden = !show;
        wrap.replaceChildren();
        if (!show) return;
        const name = view?.displayName || (mode === "IMPORTED" ? "已导入快照" : "参考目录");
        const sourceShort = mode === "IMPORTED" ? "本机快照" : "登记目录";
        const tone = workspaceState === "unavailable" ? "error"
            : pairedDeviceActive ? "paused"
                : workspaceState === "locked" ? "locked" : "editable";
        const chip = element("span", {className: "v3-extra-reference-chip"});
        chip.dataset.tone = tone;
        const trigger = element("button", {type: "button", className: "v3-extra-reference-trigger"});
        const titleText = workspaceState === "unavailable" ? `${name}（不可用）` : name;
        const metaText = workspaceState === "unavailable" ? "需新建会话"
            : pairedDeviceActive ? "配对设备暂停"
                : workspaceState === "locked" ? "已固定 · 只读" : `${sourceShort} · 首条消息后锁定`;
        trigger.title = `${titleText} · ${metaText}`;
        trigger.append(
            element("span", {className: "v3-extra-reference-name", text: titleText}),
            element("span", {className: "v3-extra-reference-meta", text: metaText})
        );
        trigger.addEventListener("click", () => {
            window.CmAgentV3Chat?.openReferenceFiles?.(true);
        });
        chip.append(trigger);
        if (workspaceState === "editable" && attached) {
            const remove = element("button", {type: "button", className: "v3-extra-reference-remove", text: "×"});
            remove.setAttribute("aria-label", `移除项目外参考资料 ${name}`);
            remove.title = "移除项目外参考资料";
            remove.disabled = Boolean(state.chatBusy);
            remove.addEventListener("click", () => { void clearWorkspaceSelection(); });
            chip.append(remove);
        }
        wrap.append(chip);
    }

    async function clearWorkspaceSelection() {
        const choice = workspaceChoice.value();
        const mode = choice?.view?.selection?.mode || "";
        if (choice.loading || choice.error || !choice.view?.editable || state.chatBusy || mode === "NONE") return false;
        try {
            const saved = await workspaceChoice.save({mode: "NONE", workspaceId: null});
            if (saved && $("chatFormStatus")) {
                setStatus($("chatFormStatus"), "已移除项目外参考资料，当前仅使用项目目录。", "neutral");
            }
            return saved;
        } catch (error) {
            if ($("chatFormStatus")) setStatus($("chatFormStatus"), error.message, "error");
            return false;
        }
    }

    function renderWorkspaceChoice() {
        if (!$("chatWorkspaceSummary")) return;
        const project = unifiedChat() ? state.chatProject : null;
        const card = $("v3OrdinaryWorkspaceContext");
        const importBtn = $("chatWorkspaceImport"), clearBtn = $("chatWorkspaceClear");
        if (project && !chatUsesWorkspace()) {
            const archived = project.state === "ARCHIVED";
            const clientDraft = project.source === "client" && !state.selectedConversationId;
            const summaryText = archived ? "已归档项目仅支持只读回看"
                : clientDraft ? "请先打开设备项目会话"
                    : "当前历史会话暂不支持附加资料";
            const statusText = archived ? "已归档项目不再发起新运行，不支持配置项目外参考资料。"
                : clientDraft ? "请从左侧打开已有设备项目会话，或在活动本地项目新建会话后配置。"
                    : "历史原生项目会话未绑定固定 Agent；如需叠加项目外参考资料，请在当前项目下新建会话。";
            $("chatWorkspaceSummary").textContent = summaryText;
            $("chatWorkspaceStatus").textContent = statusText;
            $("chatWorkspaceChoose").disabled = true;
            $("chatWorkspaceReload").disabled = true;
            $("chatWorkspaceReload").textContent = "刷新";
            if (importBtn) importBtn.hidden = true;
            if (clearBtn) clearBtn.hidden = true;
            $("chatWorkspaceNew").hidden = archived || clientDraft;
            $("chatWorkspaceNew").textContent = "新项目会话配置资料";
            $("chatWorkspaceNew").disabled = state.chatBusy || state.chatLoading || Boolean(state.activeChatRun);
            if (card) {
                card.dataset.workspaceState = "unsupported";
                card.dataset.workspaceMode = "NONE";
                card.dataset.workspaceName = "";
                card.dataset.workspacePaused = "false";
                card.dataset.workspaceDeferred = "false";
                card.dataset.workspaceCompact = "true";
                const badge = $("v3WorkspaceLockBadge");
                if (badge) {
                    badge.textContent = "仅新会话支持";
                    badge.dataset.tone = "neutral";
                    badge.hidden = false;
                }
                const meta = $("v3WorkspaceMeta");
                if (meta) meta.hidden = true;
                const hint = $("v3WorkspaceHint");
                if (hint) {
                    hint.textContent = "";
                    hint.hidden = true;
                }
            }
            if (typeof renderExtraReferenceBar === "function") renderExtraReferenceBar(project, null, "unsupported", false);
            window.CmAgentV3Chat?.setWorkspaceFiles?.(null, null);
            updateChatSendAvailability();
            return;
        }
        const choice = workspaceChoice.value(), view = choice.view;
        nativeWorkspaceImport.activate(choice.agent, choice.conversation);
        const mode = view?.selection?.mode || "";
        const attached = mode === "SELECTED" || mode === "IMPORTED";
        const activeRun = Boolean(state.activeChatRun);
        const deferredBind = Boolean(project && view?.editable && !attached && view?.deferredBindOnly && !activeRun);
        const workspaceState = choice.loading ? "loading" : choice.error ? "error"
            : !view?.available ? "unavailable" : (view.editable && !activeRun) ? "editable" : "locked";
        const pairedDeviceActive = Boolean(project && $("chatLocalClientDevice")?.value);
        const displayName = view?.displayName || "";
        if (project) {
            // 项目会话通过「项目外参考」独立子标签呈现，去掉冗余前缀与重复免责声明，仅在已附加资料时展开结构化元数据。
            $("chatWorkspaceSummary").textContent = choice.loading ? "正在读取参考资料…"
                : choice.error ? "项目外参考资料读取失败"
                    : attached ? (displayName || (mode === "IMPORTED" ? "已导入快照" : "已选参考目录"))
                        : "未附加项目外参考资料";
            $("chatWorkspaceStatus").textContent = choice.loading ? "正在从服务端核对可用参考目录…"
                : choice.error ? choice.error
                    : !view?.available ? "原参考目录已停用或变更，无法继续发送，请新建会话重新选择。"
                        : pairedDeviceActive && attached ? "本轮已选择配对设备，项目外参考资料将在本轮暂停注入。"
                            : attached ? ""
                                : activeRun && view?.editable ? "当前会话有进行中或待审批任务，请等待结束后再补充绑定参考资料。"
                                    : !view?.editable ? "会话已开始，当前无法补充绑定项目外参考资料，请新建会话配置。"
                                        : deferredBind
                                            ? "会话已开始，但尚未附加项目外参考资料；你仍可补充绑定一次，绑定后即固定不可更换。"
                                            : choice.catalog?.enabled
                                                ? "可叠加项目外只读规范或文档，每轮自动注入模型；发送首条消息后不可更改。"
                                                : "管理员尚未启用服务器登记目录，你仍可从我的电脑导入只读快照或仅使用项目目录。";
            const chooseBtn = $("chatWorkspaceChoose");
            chooseBtn.textContent = attached ? "更换资料" : deferredBind ? "补绑登记目录" : "选择登记目录";
            if (typeof chooseBtn.classList?.toggle === "function") {
                chooseBtn.classList.toggle("primary", !attached);
                chooseBtn.classList.toggle("ghost", attached);
            }
            if (importBtn) {
                importBtn.textContent = deferredBind ? "从电脑补绑导入" : "从我的电脑导入";
            }
            $("chatWorkspaceReload").textContent = "刷新";
            $("chatWorkspaceNew").textContent = attached ? "新项目会话换资料" : "新项目会话配置";
        } else {
            $("chatWorkspaceSummary").textContent = mode === "IMPORTED"
                ? `工作区：我的电脑 · ${displayName} · 已导入快照` : `工作区：${displayName || "尚未确认"}`;
            $("chatWorkspaceStatus").textContent = choice.loading ? "正在读取目录状态…" : choice.error
                || (!view?.available ? "原目录已停用或变更，请联系管理员并新建会话。" : !view?.editable
                    ? "只读参考 · 已随会话固定，换目录请新建会话。" : choice.catalog?.enabled
                        ? "只读参考 · 首条消息后固定"
                        : "工作区参考未启用，可继续普通会话。");
            const chooseBtn = $("chatWorkspaceChoose");
            chooseBtn.textContent = "选择目录";
            if (typeof chooseBtn.classList?.add === "function") {
                chooseBtn.classList.add("primary");
                chooseBtn.classList.remove("ghost");
            }
            $("chatWorkspaceReload").textContent = "重新读取";
            $("chatWorkspaceNew").textContent = "新会话换目录";
        }
        const canEdit = !choice.loading && !choice.error && Boolean(view?.editable) && !state.chatBusy && !activeRun;
        $("chatWorkspaceChoose").disabled = !canEdit;
        $("chatWorkspaceReload").disabled = choice.loading || state.chatBusy;
        if (importBtn) {
            importBtn.hidden = !project || !canEdit || attached;
            importBtn.disabled = !canEdit;
        }
        if (clearBtn) {
            clearBtn.hidden = !project || !canEdit || !attached;
            clearBtn.disabled = !canEdit;
        }
        $("chatWorkspaceNew").hidden = Boolean(!view || (view.editable && !activeRun) || (project && (project.source === "client" || project.state === "ARCHIVED")));
        $("chatWorkspaceNew").disabled = state.chatBusy || state.chatLoading || activeRun;
        // V3 结构化参考资料卡片仅在对应容器存在时渲染，不改变 V1/V2 既有工作区条行为。
        if (card) {
            card.dataset.workspaceState = workspaceState;
            card.dataset.workspaceMode = mode;
            card.dataset.workspaceName = attached ? displayName : "";
            card.dataset.workspacePaused = String(Boolean(pairedDeviceActive && attached));
            card.dataset.workspaceDeferred = String(deferredBind);
            card.dataset.workspaceCompact = String(Boolean(project && !attached && workspaceState !== "unavailable"));
            const badge = $("v3WorkspaceLockBadge");
            if (badge) {
                const badgeLabels = project ? {
                    loading: "读取中",
                    error: "读取失败",
                    unavailable: "资料不可用",
                    editable: attached ? "首条消息前可改" : deferredBind ? "可补绑一次" : "可选",
                    locked: attached ? "已固定 · 不可更换" : activeRun ? "运行中暂锁" : "已固定"
                } : {
                    loading: "读取中",
                    error: "读取失败",
                    unavailable: "资料不可用",
                    editable: "首条消息前可配置",
                    locked: "已固定 · 不可更换"
                };
                badge.textContent = badgeLabels[workspaceState] || "";
                badge.dataset.tone = workspaceState === "error" || workspaceState === "unavailable" ? "error"
                    : workspaceState === "locked" ? (project && !attached ? "neutral" : "locked")
                        : workspaceState === "editable" ? (deferredBind ? "editable" : project && !attached ? "neutral" : "editable") : "neutral";
                badge.hidden = !badge.textContent;
            }
            const meta = $("v3WorkspaceMeta");
            if (meta) {
                const hasMeta = !choice.loading && !choice.error && Boolean(view) && (!project || attached || workspaceState === "unavailable");
                meta.hidden = !hasMeta;
                if (hasMeta) {
                    const source = $("v3WorkspaceSource");
                    if (source) {
                        source.textContent = mode === "IMPORTED" ? "我的电脑 · 只读快照"
                            : mode === "SELECTED" ? (view.directory ? `服务器登记目录（${view.directory}）` : "服务器登记目录")
                                : mode === "NONE" ? (project ? "未附加项目外参考资料" : "不使用参考资料")
                                    : "沿用 Agent 默认配置";
                    }
                    const binding = $("v3WorkspaceBindingState");
                    if (binding) {
                        binding.textContent = !view.available ? "原目录已停用或变更，需新建会话"
                            : view.editable ? (project ? "发送首条消息后固定" : "待首条消息后固定（只读）")
                                : "已随会话固定，不允许中途更换";
                    }
                    const budgetRow = $("v3WorkspaceBudgetRow"), budget = $("v3WorkspaceBudget");
                    if (budgetRow && budget) {
                        const catalog = choice.catalog;
                        const showBudget = mode !== "NONE" && Number.isFinite(catalog?.maxFiles) && catalog.maxFiles > 0
                            && Number.isFinite(catalog?.maxTotalBytes) && catalog.maxTotalBytes > 0;
                        budgetRow.hidden = !showBudget;
                        if (showBudget) {
                            budget.textContent = `单轮最多 ${catalog.maxFiles} 个文件 · 总计 ≤ ${formatWorkspaceBytes(catalog.maxTotalBytes)}`;
                        }
                    }
                }
            }
            const hint = $("v3WorkspaceHint");
            if (hint) {
                if (project) {
                    hint.textContent = "";
                    hint.hidden = true;
                } else {
                    hint.hidden = false;
                    hint.textContent = workspaceState === "locked"
                        ? "普通会话发送首条消息后参考资料即锁定，不允许中途更换；如需换目录，请点击「新会话换目录」。"
                        : workspaceState === "unavailable"
                            ? "当前会话绑定的参考目录已停用或变更，无法继续发送；请新建会话后重新选择。"
                            : "参考资料仅作只读上下文注入；发送首条消息后固定，不允许中途更换。";
                }
            }
        }
        if (typeof renderExtraReferenceBar === "function") renderExtraReferenceBar(project, choice, workspaceState, pairedDeviceActive);
        const dialog = $("chatWorkspaceDialog");
        if (dialog?.open && (choice.agent !== dialog.dataset.agent || choice.conversation !== dialog.dataset.conversation || !choice.loading && !view?.editable)) dialog.close();
        syncWorkspaceFilesPreview(choice);
        updateChatSendAvailability();
    }

    function renderNativeWorkspaceImport() {
        if (!$("chatNativeStatus")) return;
        const value = nativeWorkspaceImport.value(), choice = workspaceChoice.value(), busy = nativeWorkspaceImport.busy();
        const project = unifiedChat() ? state.chatProject : null;
        const deferredBind = Boolean(project && choice.view?.editable && choice.view?.deferredBindOnly);
        const focused = document.activeElement?.id;
        $("chatWorkspaceServerPanel").hidden = nativeWorkspaceSource !== "server";
        $("chatWorkspaceComputerPanel").hidden = nativeWorkspaceSource !== "computer";
        $("chatWorkspaceServer").setAttribute("aria-pressed", String(nativeWorkspaceSource === "server"));
        $("chatWorkspaceComputer").setAttribute("aria-pressed", String(nativeWorkspaceSource === "computer"));
        $("chatWorkspaceServer").disabled = busy; $("chatWorkspaceComputer").disabled = busy;
        const canPick = nativeWorkspaceImport.canPick();
        $("chatNativeChoose").disabled = !canPick;
        if ($("chatNativeChooseFiles")) $("chatNativeChooseFiles").disabled = !canPick;
        $("chatNativeFolder").textContent = value.name
            ? (value.selectionKind === "files" ? `已选本机文件：${value.name}` : `本机文件夹：${value.name}`)
            : "尚未选择本机文件或文件夹";
        $("chatNativeStatus").textContent = [value.message, value.progress].filter(Boolean).join(" ");
        const budget = nativeWorkspaceImport.budget(), caps = value.capabilities;
        const size = bytes => bytes >= 1024 ? `${(bytes / 1024).toFixed(bytes % 1024 ? 1 : 0)} KiB` : `${bytes} B`;
        $("chatNativeBudget").textContent = caps ? `已勾选 ${budget.count}/${caps.maxFiles} 个文件 · ${size(budget.bytes)}/${size(caps.maxTotalBytes)}；单文件上限 ${size(caps.maxFileBytes)}。${budget.count && !budget.allowed ? "已超过预算，请取消部分勾选。" : ""}` : "正在预加载导入能力与预算…";
        $("chatNativeBudget").dataset.over = String(budget.count > 0 && !budget.allowed);
        const list = $("chatNativeCandidates");
        list.hidden = !value.candidates.length;
        list.replaceChildren(element("legend", {
            text: value.selectionKind === "files" ? "已选本机文件 · 核对后点击下方按钮上传" : "本机候选资料 · 默认不勾选"
        }));
        if ($("chatNativeDraftNote")) {
            const draftNote = !choice.conversation
                ? "确认上传后将立即创建一条新会话并绑定该只读快照。"
                : deferredBind
                    ? "确认上传后将立即绑定到当前会话并锁定，后续轮次生效且不可再次更换。"
                    : "";
            $("chatNativeDraftNote").textContent = draftNote;
            $("chatNativeDraftNote").hidden = !draftNote;
        }
        value.candidates.forEach((file, index) => {
            const row = element("div", {className: "workspace-option"}), label = element("label");
            const input = element("input", {id: `chatNativeFile${index}`, type: "checkbox"}); input.checked = value.selected.has(file.path); input.disabled = busy || value.phase !== "LOCAL";
            input.addEventListener("change", () => nativeWorkspaceImport.select(file.path, input.checked));
            const copy = element("span"); copy.append(element("strong", {text: file.path}), element("small", {text: size(file.size)}));
            label.append(input, copy);
            const preview = element("button", {id: `chatNativePreview${index}`, className: "button ghost compact", type: "button", text: "预览"});
            preview.disabled = busy || value.phase !== "LOCAL"; preview.setAttribute("aria-label", `仅在本机预览 ${file.path}`);
            preview.addEventListener("click", () => nativeWorkspaceImport.preview(file.path)); row.append(label, preview); list.append(row);
        });
        $("chatNativeExcluded").hidden = !value.excluded.length;
        $("chatNativeExcludedSummary").textContent = `已排除 ${value.excluded.length} 项 · 查看原因`;
        const excluded = $("chatNativeExcludedList"); excluded.replaceChildren();
        value.excluded.forEach(item => excluded.append(element("li", {text: `${item.path} · ${item.reason}`})));
        $("chatNativePreviewRegion").hidden = !value.preview; $("chatNativePreview").textContent = value.preview;
        const progress = $("chatNativeProgress"); progress.hidden = !value.requestId; progress.max = Math.max(1, value.manifest?.files.length || 0); progress.value = value.batch?.files?.filter(file => file.uploaded).length || 0;
        $("chatNativeCheck").hidden = !value.requestId; $("chatNativeCheck").disabled = busy;
        $("chatNativeComplete").hidden = !value.batch || value.batch.state !== "DRAFT" || value.attempted !== value.manifest?.files.length;
        $("chatNativeComplete").disabled = busy || !!unknownNativeBinding;
        $("chatNativeRevoke").hidden = !value.requestId; $("chatNativeRevoke").disabled = busy || !!unknownNativeBinding;
        const dialog = $("chatWorkspaceDialog");
        const serverDraftMode = dialog?.dataset?.draftMode || choice.view?.selection?.mode || "";
        const save = $("chatWorkspaceSave");
        save.textContent = nativeWorkspaceSource === "computer"
            ? value.phase === "READY"
                ? (deferredBind ? "确认补绑已导入资料" : "绑定已导入资料")
                : (deferredBind ? "上传并补绑（绑定后锁定）" : "上传所选文件并用于会话")
            : (deferredBind ? "确认补绑（绑定后锁定）" : "保存选择");
        save.disabled = nativeWorkspaceSource === "computer"
            ? busy || !!unknownNativeBinding || !(value.canConfirm || value.phase === "READY" && value.batch?.bindable)
            : choice.loading || !!choice.error || !choice.view?.editable || Boolean(state.activeChatRun)
                || (deferredBind && serverDraftMode !== "SELECTED");
        if (focused?.startsWith("chatNativeFile") || focused?.startsWith("chatNativePreview")) $(focused)?.focus({preventScroll: true});
    }

    function bindWorkspaceChoice() {
        const dialog = $("chatWorkspaceDialog");
        if (!dialog) return;
        let draft = null;
        const sameScope = scope => sessionEpoch.capture() === scope.epoch && chatWorkspaceAgent() === scope.agent
            && state.selectedConversationId === scope.conversation;
        async function adoptConversation(id, scope, batch, operationCurrent) {
            if (!sameScope(scope) || !operationCurrent()) return false;
            const project = unifiedChat() ? state.chatProject : null;
            const options = chatOptions({}, project);
            const view = await api.request(`/api/agents/${encodeURIComponent(scope.agent)}/conversations/${encodeURIComponent(id)}/workspace`, options);
            if (!sameScope(scope) || !operationCurrent() || view.selection?.mode !== "IMPORTED" || view.selection.workspaceId !== batch.id) return false;
            const conversation = await api.request(`/api/agents/${encodeURIComponent(scope.agent)}/conversations/${encodeURIComponent(id)}`, options);
            if (!sameScope(scope) || !operationCurrent() || conversation?.id !== id) return false;
            state.selectedConversationId = id;
            state.conversationAgentId = scope.agent;
            if (unifiedChat()) {
                state.chatSource = conversation;
                state.unifiedNavigation?.setCurrent(id, project, state.selectedAgentId);
                await refreshChatNavigation(scope.agent);
            }
            state.conversations = [conversation, ...state.conversations.filter(item => item.id !== id)].slice(0, 50);
            renderChatConversations(); dialog.close();
            await loadChatMessages(scope.agent, id);
            if (sessionEpoch.capture() !== scope.epoch || state.selectedAgentId !== scope.agent || state.selectedConversationId !== id) return false;
            return true;
        }
        async function reconcileBinding() {
            const pending = unknownNativeBinding; if (!pending || !sameScope(pending.context)) return false;
            const current = () => unknownNativeBinding === pending && dialog.open && sameScope(pending.context);
            const project = unifiedChat() ? state.chatProject : null;
            if (pending.context.conversation) {
                await workspaceChoice.load(pending.context.agent, pending.context.conversation);
                if (!current()) return false;
                const selection = workspaceChoice.value().view?.selection;
                if (selection?.mode === "IMPORTED" && selection.workspaceId === pending.batch.id) { dialog.close(); return true; }
                return false;
            }
            const page = project?.source === "local"
                ? {items: await api.request(`/api/projects/${encodeURIComponent(project.id)}/conversations?limit=50`, chatOptions({}, project))}
                : await api.request(`/api/agents/${encodeURIComponent(pending.context.agent)}/conversations?limit=50`);
            if (!current()) return false;
            const matches = [];
            for (const conversation of page?.items || []) {
                if (pending.previousIds.has(conversation.id) || (project && conversation.agentId !== pending.context.agent)) continue;
                const view = await api.request(`/api/agents/${encodeURIComponent(pending.context.agent)}/conversations/${encodeURIComponent(conversation.id)}/workspace`,
                    chatOptions({}, project));
                if (!current()) return false;
                if (view.selection?.mode === "IMPORTED" && view.selection.workspaceId === pending.batch.id) matches.push(conversation.id);
            }
            return matches.length === 1 ? adoptConversation(matches[0], pending.context, pending.batch, current) : false;
        }
        async function bindReady(result) {
            if (!result?.isCurrent() || !sameScope(result.context)) return;
            if (!workspaceChoice.value().view?.editable || state.chatBusy || state.chatLoading) { nativeWorkspaceImport.bindingFailed("当前会话已经开始或正在执行，请在新会话绑定资料；原选择未被覆盖。"); return; }
            readyNativeImport = result;
            const selection = {mode: "IMPORTED", workspaceId: result.batch.id}, scope = result.context;
            const project = unifiedChat() ? state.chatProject : null;
            nativeWorkspaceImport.markBinding();
            unknownNativeBinding = {context: scope, batch: result.batch, previousIds: new Set(state.conversations.map(item => item.id))};
            try {
                if (scope.conversation) {
                    const wasDeferred = Boolean(project && workspaceChoice.value().view?.deferredBindOnly);
                    if (await workspaceChoice.save(selection, result.batch, scope.bindingVersion, result.isCurrent) && sameScope(scope)) {
                        dialog.close();
                        if (wasDeferred && $("chatFormStatus") && typeof setStatus === "function") {
                            setStatus($("chatFormStatus"), "已完成项目外参考资料首次补绑，后续轮次将自动只读注入。", "neutral");
                        }
                    }
                } else {
                    const createBody = project?.source === "local"
                        ? {projectId: project.id, requestId: (state.chatCreateIntent ||= {agentId: scope.agent,
                            requestId: window.CmAgentLocalProjects.createRequestId(window.crypto)}).requestId, workspaceSelection: selection}
                        : {workspaceSelection: selection};
                    const created = await api.request(`/api/agents/${encodeURIComponent(scope.agent)}/conversations`,
                        chatOptions({method: "POST", body: JSON.stringify(createBody)}, project));
                    if (!result.isCurrent() || !sameScope(scope)) return;
                    state.chatCreateIntent = null;
                    if (!created?.id || !await adoptConversation(created.id, scope, result.batch, result.isCurrent)) throw new Error("新会话绑定尚未确认。");
                }
            } catch (error) {
                if (!result.isCurrent() || !sameScope(scope)) return;
                // 写响应未知时只做GET核对，绝不再次PUT或创建另一会话来掩盖原请求结果。
                try { if (await reconcileBinding()) return; } catch { /* 保留原错误和只读核对入口。 */ }
                if (result.isCurrent() && sameScope(scope)) nativeWorkspaceImport.bindingFailed(`${core.formatWorkspaceImportFailure(error)} 当前显示暂保留；绑定结果尚未确认，请点击“核对服务器状态”，不会重复创建会话。`);
            }
        }
        function options() {
            const choice = workspaceChoice.value(), list = $("chatWorkspaceOptions"), needle = $("chatWorkspaceSearch").value.toLocaleLowerCase();
            const project = unifiedChat() ? state.chatProject : null;
            const deferredBind = Boolean(project && choice.view?.deferredBindOnly);
            list.replaceChildren(element("legend", {text: "可选目录"}));
            const items = project
                ? (deferredBind
                    ? [...(choice.catalog?.items || [])]
                    : [{id: "NONE", name: "不使用额外参考资料", directory: "仅使用当前项目目录，不叠加项目外参考资料", available: true},
                        ...(choice.catalog?.items || [])])
                : [{id: "DEFAULT", name: "沿用 Agent 配置", directory: "使用管理员原有映射", available: true},
                    {id: "NONE", name: "不使用工作区", directory: "本会话不加入参考资料", available: true}, ...(choice.catalog?.items || [])];
            items.filter(item => item.id === "DEFAULT" || item.id === "NONE" || `${item.name} ${item.directory}`.toLocaleLowerCase().includes(needle))
                .forEach(item => {
                    const label = element("label", {className: "workspace-option"});
                    const radio = element("input", {type: "radio", value: item.id});
                    // element仅处理通用显示属性；显式设置同名分组，确保浏览器互斥取消旧选项并支持方向键切换。
                    radio.name = "workspace";
                    radio.checked = (draft?.workspaceId || draft?.mode) === item.id;
                    radio.disabled = !item.available;
                    radio.addEventListener("change", () => {
                        draft = {mode: ["DEFAULT", "NONE"].includes(item.id) ? item.id : "SELECTED",
                            workspaceId: ["DEFAULT", "NONE"].includes(item.id) ? null : item.id};
                        dialog.dataset.draftMode = draft.mode;
                        renderNativeWorkspaceImport();
                    });
                    const isSentinel = item.id === "DEFAULT" || item.id === "NONE";
                    const copy = element("span"); copy.append(element("strong", {text: item.name}),
                        element("small", {text: isSentinel ? item.directory : `${item.directory} · ${item.available ? "只读" : "已停用"}`}));
                    label.append(radio, copy); list.append(label);
                });
            if (!choice.catalog?.enabled) list.append(element("p", {text: deferredBind ? "管理员尚未启用服务器登记目录，请切换至「我的电脑」导入文件或文件夹补绑。" : "管理员尚未启用工作区参考。"}));
            else if (!choice.catalog.items?.length) list.append(element("p", {text: deferredBind ? "当前 Agent 没有可选的登记目录，请切换至「我的电脑」导入本机文件或文件夹补绑。" : "当前 Agent 没有可选的登记目录，请联系管理员。"}));
        }
        $("chatWorkspaceChoose").addEventListener("click", () => {
            const choice = workspaceChoice.value(); draft = {...choice.view.selection};
            const project = unifiedChat() ? state.chatProject : null;
            const deferredBind = Boolean(project && choice.view?.deferredBindOnly);
            if ($("chatWorkspaceHeading")) {
                $("chatWorkspaceHeading").textContent = project
                    ? (deferredBind ? "首次补充绑定项目外参考资料" : "选择项目外参考资料")
                    : "选择工作区参考目录";
            }
            if ($("chatWorkspaceSubtitle")) {
                $("chatWorkspaceSubtitle").textContent = project
                    ? (deferredBind
                        ? "当前会话已开始，本次补充绑定生效后将立即随会话固定，不允许再次更换或撤销。"
                        : "仅作为只读参考叠加注入模型，不会修改或覆盖当前项目目录；发送首条消息后锁定。")
                    : "资料仅作只读参考，首条消息后固定；换目录请新建会话。";
            }
            readyNativeImport = null; unknownNativeBinding = null;
            nativeWorkspaceImport.discard(); nativeWorkspaceSource = choice.view.selection.mode === "IMPORTED" ? "computer" : "server";
            dialog.dataset.agent = choice.agent; dialog.dataset.conversation = choice.conversation;
            dialog.dataset.draftMode = draft?.mode || "";
            $("chatWorkspaceSearch").value = ""; $("chatWorkspaceDialogStatus").textContent = "";
            options(); renderNativeWorkspaceImport(); dialog.showModal(); (nativeWorkspaceSource === "computer" ? ($("chatNativeChooseFiles") || $("chatNativeChoose")) : $("chatWorkspaceSearch")).focus();
        });
        $("chatWorkspaceImport")?.addEventListener?.("click", () => {
            const choose = $("chatWorkspaceChoose");
            if (!choose || choose.disabled) return;
            choose.click();
            $("chatWorkspaceComputer")?.click?.();
        });
        $("chatWorkspaceClear")?.addEventListener?.("click", () => {
            if (typeof clearWorkspaceSelection === "function") void clearWorkspaceSelection();
        });
        ["chatWorkspaceClose", "chatWorkspaceCancel"].forEach(id => $(id).addEventListener("click", () => dialog.close()));
        dialog.addEventListener("close", () => {
            nativeWorkspaceImport.discard(); readyNativeImport = null; unknownNativeBinding = null;
            // 右侧工作台收起时从输入栏菜单打开弹窗，关闭后焦点退回输入栏入口，避免焦点丢失到 body。
            const choose = $("chatWorkspaceChoose");
            (choose && !choose.disabled && choose.getClientRects?.().length ? choose : $("v3ComposerFiles") || choose)?.focus();
        });
        $("chatWorkspaceServer").addEventListener("click", () => {
            nativeWorkspaceSource = "server"; nativeWorkspaceImport.discard(); readyNativeImport = null; unknownNativeBinding = null;
            if (draft?.mode === "IMPORTED") draft = {mode: unifiedChat() && state.chatProject ? "NONE" : "DEFAULT", workspaceId: null};
            dialog.dataset.draftMode = draft?.mode || "";
            options(); renderNativeWorkspaceImport(); $("chatWorkspaceSearch").focus();
        });
        $("chatWorkspaceComputer").addEventListener("click", () => { nativeWorkspaceSource = "computer"; renderNativeWorkspaceImport(); ($("chatNativeChooseFiles") || $("chatNativeChoose")).focus(); });
        $("chatNativeChooseFiles")?.addEventListener?.("click", () => { readyNativeImport = null; unknownNativeBinding = null; nativeWorkspaceImport.pickFiles?.(); });
        $("chatNativeChoose").addEventListener("click", () => { readyNativeImport = null; unknownNativeBinding = null; nativeWorkspaceImport.pick(); });
        $("chatNativeCheck").addEventListener("click", async () => {
            const pending = unknownNativeBinding;
            try {
                if (pending) { if (!await reconcileBinding() && unknownNativeBinding === pending && sameScope(pending.context)) nativeWorkspaceImport.bindingFailed("尚未唯一确认绑定结果，请核对会话列表或稍后再次只读核对；不会重新创建会话。"); }
                else await bindReady(await nativeWorkspaceImport.check());
            } catch (error) { if (pending && unknownNativeBinding === pending && sameScope(pending.context)) nativeWorkspaceImport.bindingFailed(`${core.formatWorkspaceImportFailure(error)} 请继续只读核对。`); }
        });
        $("chatNativeComplete").addEventListener("click", async () => bindReady(await nativeWorkspaceImport.check(true)));
        $("chatNativeRevoke").addEventListener("click", () => nativeWorkspaceImport.revoke());
        $("chatWorkspaceSearch").addEventListener("input", options);
        $("chatWorkspaceReload").addEventListener("click", () => {
            state.workspacePreviewReloadToken = (state.workspacePreviewReloadToken || 0) + 1;
            nativeWorkspaceImport.refresh();
            workspaceChoice.load(chatWorkspaceAgent(), state.selectedConversationId);
        });
        $("chatNativeCandidates").addEventListener("keydown", event => { if (event.key === "Enter" && event.target?.matches?.('input[type="checkbox"]')) event.preventDefault(); });
        $("chatWorkspaceNew").addEventListener("click", () => {
            const action = unifiedChat() ? openUnifiedDraft(state.chatProject || null) : createChatConversation();
            action.then(() => {
                if (chatUsesWorkspace() && !$("chatWorkspaceChoose").disabled) $("chatWorkspaceChoose").click();
            }).catch(error => setStatus($("chatFormStatus"), error.message, "error"));
        });
        $("chatWorkspaceForm").addEventListener("submit", async event => {
            event.preventDefault(); const button = $("chatWorkspaceSave"); if (button.disabled) return;
            const wasDeferred = Boolean(unifiedChat() && state.chatProject && workspaceChoice.value().view?.deferredBindOnly);
            if (nativeWorkspaceSource === "computer") {
                await bindReady(nativeWorkspaceImport.value().phase === "READY" ? readyNativeImport : await nativeWorkspaceImport.confirm());
                return;
            }
            if (wasDeferred && draft?.mode !== "SELECTED") {
                $("chatWorkspaceDialogStatus").textContent = "会话已开始，请先选择一个可用的登记目录，或切换至「我的电脑」导入文件。";
                return;
            }
            button.disabled = true;
            try {
                if (await workspaceChoice.save(draft)) {
                    dialog.close();
                    if (wasDeferred && $("chatFormStatus") && typeof setStatus === "function") {
                        setStatus($("chatFormStatus"), "已完成项目外参考资料首次补绑，后续轮次将自动只读注入。", "neutral");
                    }
                }
            }
            catch (error) { $("chatWorkspaceDialogStatus").textContent = `${error.message} 关闭后重新读取目录状态。`; }
            finally { button.disabled = false; }
        });
    }

    async function initializeChatPage(workspaceTarget) {
        if (!$("chatPage")) return;
        loadLocalClientDevices().catch(() => {});
        if (unifiedChat()) {
            await initializeUnifiedNavigation(workspaceTarget);
            return;
        }
        if (!state.selectedAgentId) {
            renderChatConversations();
            renderChatWelcome("暂无可用 Agent，请先创建并启用一个 Agent。");
            return;
        }
        await loadConversations(state.selectedAgentId);
        chatUx.activate();
        if (state.selectedConversationId) {
            await loadChatMessages(state.selectedAgentId, state.selectedConversationId);
        } else {
            renderChatWelcome("当前 Agent 还没有会话，发送第一条消息即可开始。");
        }
    }

    function unifiedChat() {
        return consoleVersion === "v3" && Boolean($("chatPage") && $("v3UnifiedConversationNavigation"));
    }

    function hasWorkspaceSidebar() {
        return consoleVersion === "v3" && Boolean($("v3SidebarDialogs"));
    }

    function chatWorkspaceAgent() {
        return (unifiedChat() && state.chatSource?.id === state.selectedConversationId
            ? state.chatSource.agentId : state.selectedAgentId) || "";
    }

    function chatUsesWorkspace() {
        if (!$("chatWorkspaceSummary")) return false;
        if (!unifiedChat() || !state.chatProject) return true;
        if (state.selectedConversationId) {
            return Boolean(state.chatSource?.id === state.selectedConversationId && state.chatSource?.agentId);
        }
        return state.chatProject.source === "local" && state.chatProject.state === "ACTIVE";
    }

    function chatBase(agentId, conversationId) {
        const id = encodeURIComponent(conversationId);
        return unifiedChat() ? window.CmAgentV3ConversationNavigation.conversationBase(conversationId)
            : `/api/agents/${encodeURIComponent(agentId)}/conversations/${id}`;
    }

    function chatOptions(options, project = state.chatProject) {
        if (!unifiedChat() || !project) return options;
        return {...options, headers: {...options?.headers, ...window.CmAgentV3ConversationNavigation.headersFor(project)}};
    }

    function sameChat(agentId, conversationId) {
        return state.selectedConversationId === conversationId && (unifiedChat() || state.selectedAgentId === agentId);
    }

    function approvalPath(approval) {
        const base = chatBase(approval.agentId, approval.conversationId);
        return base + (unifiedChat() ? `/runs/${encodeURIComponent(approval.runId)}` : "")
            + `/approvals/${encodeURIComponent(approval.approvalId)}`;
    }

    function refreshChatNavigation(agentId) {
        return unifiedChat() ? state.unifiedNavigation?.refresh(state.chatProject) : loadConversations(agentId);
    }

    async function initializeUnifiedNavigation(workspaceTarget) {
        const session = sessionEpoch.capture();
        if (!state.unifiedNavigation) chooseChatScope(null, "");
        const params = new URLSearchParams(window.location.search || "");
        const linkedLocalId = !workspaceTarget ? params.get("projectId") : null;
        const linkedClientId = !workspaceTarget && !linkedLocalId ? params.get("clientProjectId") : null;
        const hasLinkedProject = Boolean(linkedLocalId || linkedClientId);
        await initializeWorkspaceSidebar({remember: !workspaceTarget && !hasLinkedProject});
        if (!sessionEpoch.isCurrent(session)) return;
        if (workspaceTarget) {
            await openFromWorkspaceSidebar(workspaceTarget);
        } else if (hasLinkedProject) {
            const opened = await state.unifiedNavigation?.openProjectById?.(
                linkedLocalId ? "local" : "client",
                linkedLocalId || linkedClientId
            ).catch((error) => {
                if (sessionEpoch.isCurrent(session)) setStatus($("chatFormStatus"), error.message, "error");
                return false;
            });
            if (!sessionEpoch.isCurrent(session)) return;
            if (!opened && !state.selectedConversationId) await openUnifiedDraft(null);
        } else if (!state.selectedConversationId) {
            await openUnifiedDraft(null);
        }
    }

    function handleUnifiedProjectUpdated(updated) {
        if (!updated?.id || !state.chatProject) return;
        if (state.chatProject.id !== updated.id || state.chatProject.source !== updated.source) return;
        state.chatProject = {...state.chatProject, ...updated};
        updateUnifiedProjectContext();
        updateChatSendAvailability();
    }

    function collectChatKnownRunIds() {
        const ordered = [];
        const add = (id) => { if (id && !ordered.includes(id)) ordered.push(id); };
        add(state.activeChatRun?.id);
        for (let i = (state.chatMessages?.length || 0) - 1; i >= 0; i -= 1) {
            add(state.chatMessages[i]?.runId);
        }
        for (const approval of state.pendingApprovals?.values?.() || []) add(approval?.runId);
        for (const approval of state.approvalHistory || []) add(approval?.runId);
        for (const runId of Object.keys(state.chatRunStatuses || {})) add(runId);
        return ordered;
    }

    function collectChatClientCommandIds() {
        const helper = window.CmAgentV3ProjectOperations;
        if (!helper?.extractCommandIds) return [];
        const texts = [];
        for (const approval of state.pendingApprovals?.values?.() || []) {
            for (const item of approval?.items || []) texts.push(item?.inputSummary || "");
        }
        for (const approval of state.approvalHistory || []) {
            for (const item of approval?.items || []) texts.push(item?.inputSummary || "");
        }
        return helper.extractCommandIds(texts);
    }

    function syncChatProjectOperations() {
        if (!unifiedChat()) return;
        const runIds = collectChatKnownRunIds();
        const latestRunId = runIds[0] || "";
        const agentId = chatWorkspaceAgent();
        const runLinkHref = agentId && latestRunId
            ? `/console/v3/runs.html?${new URLSearchParams({agentId, runId: latestRunId})}`
            : "/console/v3/runs.html";
        window.CmAgentV3Chat?.setRunsLinkHref?.(runLinkHref);
        const container = window.CmAgentV3Chat?.getProjectOperationsContainer?.();
        if (!container || !window.CmAgentV3ProjectOperations) return;
        if (!state.chatProject) {
            state.chatProjectOperationsPanel?.setContext({project: null, runIds: []});
            return;
        }
        if (!state.chatProjectOperationsPanel) {
            const session = sessionEpoch.capture();
            state.chatProjectOperationsPanel = window.CmAgentV3ProjectOperations.createPanel({
                document,
                host: window,
                container,
                api,
                isCurrent: () => sessionEpoch.isCurrent(session) && unifiedChat(),
                title: "本会话项目受控操作"
            });
        }
        state.chatProjectOperationsPanel.setContext({
            project: state.chatProject,
            runIds,
            commandIds: state.chatProject.source === "client" ? collectChatClientCommandIds() : [],
            autoLoad: runIds.length > 0
        });
    }

    async function initializeWorkspaceSidebar(options) {
        if (state.unifiedNavigation) return;
        const session = sessionEpoch.capture();
        const key = `cm-agent.v3.chat:${state.currentUser?.tenantId || ""}:${state.currentUser?.principalId || ""}`;
        const report = error => {
            if (!sessionEpoch.isCurrent(session)) return;
            const status = $("chatFormStatus") || $("v3SidebarStatus");
            if (status) {
                status.hidden = false;
                setStatus(status, error.message, "error");
            }
        };
        state.unifiedNavigation = window.CmAgentV3ConversationNavigation.create({
            document, host: window, api, isCurrent: () => sessionEpoch.isCurrent(session),
            localProjects: window.CmAgentLocalProjects, storageKey: key,
            onSelect: (id, project, agentId) => openFromWorkspaceSidebar({id, project, agentId}),
            onDraft: project => openFromWorkspaceSidebar({project}),
            onRename: updated => {
                if (typeof applyUnifiedConversationRename === "function") applyUnifiedConversationRename(updated);
            },
            onDelete: deletedId => {
                if (typeof handleUnifiedConversationDeleted === "function") handleUnifiedConversationDeleted(deletedId);
            },
            onProjectUpdated: updated => handleUnifiedProjectUpdated(updated),
            onError: report
        });
        await state.unifiedNavigation.mount(options).catch(report);
    }

    async function openFromWorkspaceSidebar({id, project, agentId}) {
        if (!unifiedChat()) {
            // 跨页只带本次选择，不修改地址白名单；进入聊天后继续由原接口核验会话和项目归属。
            await loadMultiPage(multiPagePaths.chatPage, {workspaceTarget: {id, project, agentId}});
        } else if (id) {
            await selectUnifiedConversation(id, project, agentId);
        } else {
            await openUnifiedDraft(project);
        }
    }

    function chooseChatScope(project, conversationId) {
        chatLoadRevision.invalidate();
        conversationLoadRevision.invalidate();
        state.chatProject = project;
        state.chatSource = null;
        state.chatCreateIntent = null;
        clearReferencedProjectPaths();
        state.selectedConversationId = conversationId;
        state.chatLoading = Boolean(conversationId);
        state.pendingApprovals.clear();
        approvalDrafts.clear();
        resetApprovalHistory();
        setActiveChatRun(null);
        nativeWorkspaceImport.reset();
        workspaceChoice.reset();
        const device = $("chatLocalClientDevice");
        if (device) device.value = "";
        updateUnifiedProjectContext();
        chatUx.activate();
        renderChatApprovals();
        renderApprovalHistory();
    }

    function updateUnifiedProjectContext() {
        if (!unifiedChat()) return;
        const project = state.chatProject;
        // 以 body.dataset.chatScope 作为 V3 工作台与输入栏入口的单一会话作用域来源。
        document.body.dataset.chatScope = !project ? "ordinary"
            : project.source === "client" ? "project-client" : "project-local";
        const name = project?.name || project?.displayName || "项目";
        const deviceSelect = $("chatLocalClientDevice");
        const device = deviceSelect?.value && deviceSelect.selectedOptions[0]?.textContent;
        const scopeLabel = $("v3ChatScopeLabel");
        scopeLabel.textContent = project?.source === "client" ? "原项目设备" : device || (project ? "项目目录" : "");
        scopeLabel.hidden = !scopeLabel.textContent;
        scopeLabel.title = scopeLabel.textContent;
        const scopeName = $("chatCurrentAgent");
        scopeName.textContent = project ? name : "独立会话";
        scopeName.title = scopeName.textContent;
        $("v3UnifiedProjectContext").hidden = !project;
        $("v3OrdinaryWorkspaceContext").hidden = false;
        $("v3OrdinaryClientContext").hidden = project?.source === "client";
        $("v3UnifiedProjectModeRow").hidden = project?.source !== "local" || Boolean($("chatLocalClientDevice")?.value);
        if (project && $("v3UnifiedProjectFiles")) {
            $("v3UnifiedProjectFiles").disabled = false;
        }
        const session = sessionEpoch.capture();
        window.CmAgentV3Chat?.setFilesProject?.(project, {
            request: api.request,
            headers: window.CmAgentV3ConversationNavigation.headersFor(project),
            valid: () => sessionEpoch.isCurrent(session)
        });
        renderReferencedProjectPaths();
        renderWorkspaceChoice();
        if (typeof syncChatProjectOperations === "function") syncChatProjectOperations();
        if (typeof refreshChatProjectAgentTools === "function") void refreshChatProjectAgentTools();
    }

    function hideChatProjectAgentToolsBar() {
        const bar = $("v3ProjectAgentToolsBar");
        if (!bar) return;
        bar.hidden = true;
        delete bar.dataset.state;
        state.chatProjectAgentTools = null;
    }

    async function refreshChatProjectAgentTools(agentIdOverride) {
        const bar = $("v3ProjectAgentToolsBar");
        if (!bar || !unifiedChat()) return;
        const project = state.chatProject;
        const agentId = agentIdOverride ?? ($("chatAgentSelect")?.value || state.selectedAgentId || "");
        if (!project || project.source !== "local" || !agentId) {
            chatProjectToolsRevision.invalidate();
            hideChatProjectAgentToolsBar();
            return;
        }
        const session = sessionEpoch.capture();
        const revision = chatProjectToolsRevision.issue();
        try {
            const view = await api.request(`/api/projects/tools/agents/${encodeURIComponent(agentId)}`, {
                headers: {"X-CM-Agent-Local-Project": "1"}
            });
            if (!sessionEpoch.isCurrent(session)
                    || !chatProjectToolsRevision.isCurrent(revision)
                    || state.chatProject !== project
                    || ($("chatAgentSelect")?.value || state.selectedAgentId || "") !== agentId) {
                return;
            }
            state.chatProjectAgentTools = view;
            renderChatProjectAgentToolsBar(view);
        } catch (error) {
            if (!sessionEpoch.isCurrent(session) || !chatProjectToolsRevision.isCurrent(revision)) return;
            hideChatProjectAgentToolsBar();
        }
    }

    function renderChatProjectAgentToolsBar(view, busy = false, errorMessage = "") {
        const bar = $("v3ProjectAgentToolsBar");
        const text = $("v3ProjectAgentToolsText");
        const readBtn = $("v3ProjectAgentGrantReadBtn");
        const fullBtn = $("v3ProjectAgentGrantFullBtn");
        const manageLink = $("v3ProjectAgentManageLink");
        if (!bar || !text) return;

        bar.hidden = false;
        if (errorMessage) {
            bar.dataset.state = "error";
            text.textContent = errorMessage;
        } else if (!view?.readable) {
            bar.dataset.state = "missing";
            text.textContent = view?.manageable
                    ? "当前 Agent 尚未开启项目文件访问，对话中无法读取本项目文件。"
                    : "当前 Agent 尚未开通项目文件访问权限，请联系管理员在 Agent 管理页开启。";
        } else {
            bar.dataset.state = "ready";
            const label = PROJECT_TOOL_PROFILE_LABELS[view.profile] || "自定义";
            const count = Array.isArray(view.grantedTools) ? view.grantedTools.length : 0;
            text.textContent = `当前 Agent 项目能力：${label}（${count} 项受管项目工具已就绪）`;
        }

        const canManage = Boolean(view?.manageable);
        if (readBtn) {
            readBtn.hidden = !canManage || Boolean(view?.readable);
            readBtn.disabled = busy;
        }
        if (fullBtn) {
            fullBtn.hidden = !canManage || view?.profile === "FULL";
            fullBtn.textContent = view?.readable ? "升级为完整研发" : "开启读写与命令";
            fullBtn.disabled = busy;
        }
        if (manageLink) {
            manageLink.hidden = !canManage || !view?.readable;
        }
    }

    async function applyChatProjectAgentToolsProfile(profile) {
        const agentId = $("chatAgentSelect")?.value || state.selectedAgentId || "";
        const project = state.chatProject;
        if (!agentId || !project || project.source !== "local") return;
        const session = sessionEpoch.capture();
        const revision = chatProjectToolsRevision.issue();
        const label = PROJECT_TOOL_PROFILE_LABELS[profile] || profile;
        renderChatProjectAgentToolsBar(state.chatProjectAgentTools, true);
        if ($("v3ProjectAgentToolsText")) {
            $("v3ProjectAgentToolsText").textContent = `正在为当前 Agent 开启「${label}」项目能力…`;
        }
        try {
            const updated = await api.request(`/api/projects/tools/agents/${encodeURIComponent(agentId)}`, {
                method: "PUT",
                headers: {"X-CM-Agent-Local-Project": "1"},
                body: JSON.stringify({profile})
            });
            if (!sessionEpoch.isCurrent(session) || !chatProjectToolsRevision.isCurrent(revision)) return;
            state.chatProjectAgentTools = updated;
            renderChatProjectAgentToolsBar(updated, false);
            setStatus($("chatFormStatus"), `已为当前 Agent 开启「${label}」项目能力，可直接发送消息读取本项目文件。`, "success");
        } catch (error) {
            if (!sessionEpoch.isCurrent(session) || !chatProjectToolsRevision.isCurrent(revision)) return;
            renderChatProjectAgentToolsBar(state.chatProjectAgentTools, false, error.message || "开启项目能力失败，请重试。");
        }
    }

    async function openUnifiedDraft(project) {
        if (state.chatBusy || state.approvalSubmissions.size) return;
        chooseChatScope(project, "");
        state.unifiedNavigation?.setCurrent("", project);
        renderChatWelcome(project ? "选择 Agent 后发送第一条项目消息。" : "选择 Agent 后发送第一条消息。");
        window.CmAgentV3?.closeNavigation(false);
        if (chatUsesWorkspace() && state.selectedAgentId) await workspaceChoice.load(state.selectedAgentId, "");
        $("chatAgentSelect")?.focus();
    }

    async function selectUnifiedConversation(id, project, rememberedAgentId) {
        if (!id || state.chatBusy || state.approvalSubmissions.size) return;
        chooseChatScope(project, id);
        const session = sessionEpoch.capture();
        const revision = chatLoadRevision.issue();
        renderChatWelcome("", true, "loading");
        let value;
        try {
            value = await api.request(chatBase(null, id), chatOptions({}, project));
        } catch (error) {
            if (sessionEpoch.isCurrent(session) && chatLoadRevision.isCurrent(revision) && state.selectedConversationId === id) {
                renderChatWelcome("请从侧栏重新打开会话。", true, "unavailable");
                setStatus($("chatFormStatus"), error.message, "error");
            }
            return;
        }
        if (!sessionEpoch.isCurrent(session) || !chatLoadRevision.isCurrent(revision) || state.selectedConversationId !== id) return;
        state.chatSource = value.conversation;
        const preferred = rememberedAgentId || value.lastAgentId;
        state.selectedAgentId = preferred && state.agents.some(agent => agent.id === preferred && agent.enabled !== false)
            ? preferred : "";
        updateAgentOptions();
        state.unifiedNavigation?.setCurrent(id, project, state.selectedAgentId);
        if (typeof refreshChatProjectAgentTools === "function") void refreshChatProjectAgentTools(state.selectedAgentId);
        window.CmAgentV3?.closeNavigation?.();
        await loadChatMessages(state.selectedAgentId, id);
    }

    async function ensureUnifiedConversation(agentId) {
        if (state.selectedConversationId) return state.selectedConversationId;
        const project = state.chatProject;
        if (project?.state === "ARCHIVED") throw new Error("已归档项目仅支持只读查看，不能新建会话。");
        const session = sessionEpoch.capture();
        const idGenerator = project?.source === "client" ? window.CmAgentClientProjects : window.CmAgentLocalProjects;
        const intent = project ? state.chatCreateIntent ||= {agentId, requestId: idGenerator.createRequestId(window.crypto)} : null;
        const targetAgentId = intent?.agentId || agentId;
        let created;
        if (project?.source === "client") {
            created = await api.request(`/api/client-projects/${encodeURIComponent(project.id)}/conversations`,
                chatOptions({method: "POST", body: JSON.stringify({requestId: intent.requestId, agentId: targetAgentId})}, project));
        } else {
            const selectedExtra = project ? workspaceChoice.payload().workspaceSelection : null;
            const body = project
                ? {projectId: project.id, requestId: intent.requestId,
                    ...(selectedExtra && selectedExtra.mode !== "NONE" && selectedExtra.mode !== "DEFAULT"
                        ? {workspaceSelection: selectedExtra} : {})}
                : workspaceChoice.payload();
            created = await api.request(`/api/agents/${encodeURIComponent(targetAgentId)}/conversations`,
                chatOptions({method: "POST", body: JSON.stringify(body)}, project));
        }
        if (!sessionEpoch.isCurrent(session) || state.chatProject !== project) return "";
        // 第一次发送成功建会话后，输入改由会话 ID 管理。原项目的新会话入口应恢复为空。
        chatUx.forgetDraft();
        state.selectedConversationId = created.id;
        chatUx.rememberDraft();
        state.chatSource = created;
        state.chatCreateIntent = null;
        state.unifiedNavigation?.setCurrent(created.id, project, state.selectedAgentId);
        return created.id;
    }

    function localClientPlatformLabel(platform) {
        return ({WINDOWS: "Windows", MACOS: "macOS", LINUX: "Linux"})[platform] || "未知平台";
    }

    function localClientDeviceStateLabel(state) {
        return state === "ACTIVE" ? "已配对" : "已撤销";
    }

    function parseLocalClientPairPackage() {
        const text = $("localClientPairPackage")?.value?.trim() || "";
        if (!text) throw new Error("请粘贴客户端配对包。");
        let value;
        try {
            value = JSON.parse(text);
        } catch {
            throw new Error("配对包不是有效 JSON，请重新复制完整内容。");
        }
        const fields = ["requestId", "nonce", "deviceName", "platform", "publicKey", "proof"];
        if (fields.some((field) => typeof value?.[field] !== "string" || !value[field].trim())) {
            throw new Error("配对包缺少客户端签名或设备字段。");
        }
        if (!["WINDOWS", "MACOS", "LINUX"].includes(value.platform)) {
            throw new Error("配对包中的操作系统类别无效。");
        }
        return value;
    }

    function renderLocalClientPairPreview(failSoftly = true) {
        const preview = $("localClientPairPreview");
        if (!preview) return null;
        try {
            const value = parseLocalClientPairPackage();
            $("localClientPairDeviceName").textContent = value.deviceName;
            $("localClientPairPlatform").textContent = localClientPlatformLabel(value.platform);
            preview.hidden = false;
            return value;
        } catch (error) {
            preview.hidden = true;
            if (!failSoftly) throw error;
            return null;
        }
    }

    async function copyLocalClientCommand(button) {
        const command = $(button?.dataset?.commandCopy)?.textContent?.trim();
        const status = $(button?.dataset?.commandStatus);
        if (!command) {
            setStatus(status, "未找到要复制的命令，请刷新页面后重试。", "error");
            return;
        }
        const original = button.textContent;
        button.disabled = true;
        try {
            await writeClipboardText(command);
            button.textContent = "已复制";
            setStatus(status, "命令已复制。", "success");
        } catch {
            setStatus(status, "浏览器未允许复制，请手动选择命令文本。", "error");
        } finally {
            button.disabled = false;
            window.setTimeout(() => {
                if (button.isConnected) button.textContent = original;
            }, 1800);
        }
    }

    async function writeClipboardText(text) {
        if (window.navigator?.clipboard?.writeText) {
            try {
                await window.navigator.clipboard.writeText(text);
                return;
            } catch {
                // HTTP 非安全上下文或浏览器权限可能拒绝 Clipboard API，继续使用同一次点击内的兼容路径。
            }
        }
        const field = document.createElement("textarea");
        field.value = text;
        field.setAttribute("readonly", "");
        field.style.position = "fixed";
        field.style.opacity = "0";
        field.style.pointerEvents = "none";
        document.body.append(field);
        try {
            field.focus();
            field.select();
            field.setSelectionRange(0, field.value.length);
            if (!document.execCommand?.("copy")) throw new Error("COPY_UNAVAILABLE");
        } finally {
            field.remove();
        }
    }

    async function confirmLocalClientPair() {
        const button = $("confirmLocalClientPairBtn");
        const status = $("localClientPairStatus");
        let pairing;
        try {
            pairing = parseLocalClientPairPackage();
        } catch (error) {
            setStatus(status, error.message, "error");
            return;
        }
        await withSubmitState(button, async () => {
            setStatus(status, "正在登记客户端签名…", "neutral");
            const pending = await api.request("/api/local-client/pairings", {
                method: "POST",
                body: JSON.stringify(pairing)
            });
            const confirmed = await api.request(
                `/api/local-client/pairings/${encodeURIComponent(pending.pairingId)}/confirm`,
                {method: "POST", body: "{}"}
            );
            if (confirmed.state !== "CONFIRMED" || !confirmed.deviceId) {
                throw new Error("服务端未返回已确认设备，请刷新设备列表核对。");
            }
            $("localClientPairPackage").value = "";
            $("localClientPairPreview").hidden = true;
            state.selectedLocalClientDeviceId = confirmed.deviceId;
            await loadLocalClientDevices();
            setStatus(status, "服务端已确认配对。请确认目标电脑的本机客户端终端也显示配对完成；客户端完成前设备不能执行操作。", "neutral");
        });
    }

    async function loadLocalClientDevices(session = sessionEpoch.capture(), focusDeviceId = "") {
        const revision = localClientLoadRevision.issue();
        try {
            const devices = await api.request("/api/local-client/devices");
            if (!sessionEpoch.isCurrent(session) || !localClientLoadRevision.isCurrent(revision)) return;
            state.localClientDevices = Array.isArray(devices) ? devices : [];
            if (!state.localClientDevices.some((device) => device.deviceId === state.selectedLocalClientDeviceId)) {
                state.selectedLocalClientDeviceId = state.localClientDevices.find((device) => device.state === "ACTIVE")?.deviceId
                    || state.localClientDevices[0]?.deviceId || "";
            }
            state.localClientRevokeArmed = "";
            renderLocalClientDevices("", focusDeviceId);
            renderChatLocalClientOptions();
            setStatus($("localClientDeviceStatus"), "", "neutral");
        } catch (error) {
            if (!sessionEpoch.isCurrent(session) || !localClientLoadRevision.isCurrent(revision)) return;
            state.localClientDevices = [];
            renderLocalClientDevices(error.message);
            renderChatLocalClientOptions(error.message);
            setStatus($("localClientDeviceStatus"), `无法读取本机客户端：${error.message}`, "error");
        }
    }

    function renderLocalClientDevices(errorMessage = "", focusDeviceId = "") {
        const list = $("localClientDeviceList");
        if (!list) return;
        const count = $("localClientDeviceCount");
        let focusTarget = null;
        list.replaceChildren();
        if (count) count.textContent = `共 ${state.localClientDevices.length} 台`;
        if (errorMessage) {
            list.append(emptyState(`无法读取本机客户端：${errorMessage}`));
            renderLocalClientDeviceDetail();
            return;
        }
        if (!state.localClientDevices.length) {
            list.append(emptyState("还没有已配对设备。先在电脑上运行本机客户端并生成配对包。"));
            renderLocalClientDeviceDetail();
            return;
        }
        for (const device of state.localClientDevices) {
            const item = element("article", {className: "resource-item"});
            item.classList.toggle("active", device.deviceId === state.selectedLocalClientDeviceId);
            const button = element("button", {className: "local-client-device-row", type: "button"});
            button.setAttribute("aria-pressed", String(device.deviceId === state.selectedLocalClientDeviceId));
            button.setAttribute("aria-controls", "localClientDeviceDetail");
            button.append(
                element("strong", {text: device.displayName || "未命名设备"}),
                element("span", {text: `${localClientPlatformLabel(device.platform)} · ${localClientDeviceStateLabel(device.state)}`})
            );
            button.addEventListener("click", () => {
                state.selectedLocalClientDeviceId = device.deviceId;
                state.localClientRevokeArmed = "";
                renderLocalClientDevices("", device.deviceId);
            });
            item.append(button);
            list.append(item);
            if (device.deviceId === focusDeviceId) focusTarget = button;
        }
        renderLocalClientDeviceDetail();
        focusTarget?.focus({preventScroll: true});
    }

    function renderLocalClientDeviceDetail(restoreRevokeFocus = false) {
        const container = $("localClientDeviceDetail");
        if (!container) return;
        const device = state.localClientDevices.find((item) => item.deviceId === state.selectedLocalClientDeviceId);
        if (!device) {
            container.replaceChildren(emptyState("尚未选择设备。设备列表不表示客户端当前在线。"));
            return;
        }
        const heading = element("div", {className: "local-client-detail-heading"});
        const title = element("div");
        title.append(
            element("h2", {text: device.displayName || "未命名设备"}),
            element("p", {text: "设备在线状态由本机客户端独立维护，此页只显示服务端配对状态。"})
        );
        const badge = element("span", {className: "status-badge", text: localClientDeviceStateLabel(device.state)});
        badge.dataset.tone = device.state === "ACTIVE" ? "success" : "neutral";
        heading.append(title, badge);
        const details = element("dl", {className: "local-client-detail-list"});
        [
            ["平台", localClientPlatformLabel(device.platform)],
            ["设备标识", device.deviceId],
            ["配对时间", core.formatDateTime(device.createdAt)],
            ["状态版本", device.version],
            ["最近更新", core.formatDateTime(device.updatedAt)]
        ].forEach(([label, value]) => details.append(element("dt", {text: label}), element("dd", {text: value})));
        container.replaceChildren(heading, details);
        if (device.state !== "ACTIVE") {
            container.append(emptyState("设备已撤销，不会再签发挑战、领取任务或建立新的单轮授权。"));
            return;
        }
        const danger = element("div", {className: "local-client-revoke-zone"});
        danger.append(element("p", {text: "撤销会立即阻断新挑战和未派发任务；已经发生的文件、网络或命令副作用不会回滚。"}));
        const revoke = element("button", {
            className: "button danger",
            type: "button",
            text: state.localClientRevokeArmed === device.deviceId ? "再次点击确认撤销" : "撤销此设备"
        });
        revoke.addEventListener("click", () => revokeLocalClientDevice(device));
        danger.append(revoke);
        container.append(danger);
        if (restoreRevokeFocus) revoke.focus({preventScroll: true});
    }

    async function revokeLocalClientDevice(device) {
        if (state.localClientRevokeArmed !== device.deviceId) {
            state.localClientRevokeArmed = device.deviceId;
            renderLocalClientDeviceDetail(true);
            setStatus($("globalStatus"), "再次点击确认撤销；已发生的文件、网络或命令副作用不会回滚。", "neutral");
            return;
        }
        const button = document.querySelector(".local-client-revoke-zone .button");
        try {
            await withSubmitState(button, async () => {
                await api.request(`/api/local-client/devices/${encodeURIComponent(device.deviceId)}/revoke`, {
                    method: "POST",
                    body: JSON.stringify({expectedVersion: device.version})
                });
                await loadLocalClientDevices(sessionEpoch.capture(), device.deviceId);
            });
            setStatus($("globalStatus"), "设备已撤销；后续挑战、领取和新的单轮授权将被拒绝。", "success");
        } catch (error) {
            state.localClientRevokeArmed = "";
            await loadLocalClientDevices(sessionEpoch.capture(), device.deviceId).catch(() => {});
            setStatus($("globalStatus"), error.status === 409
                ? `${error.message} 设备状态已变化，已刷新列表；请核对后重新决定。`
                : `${error.message} 撤销结果尚未确认，请刷新设备列表核对，不会自动重复撤销。`, "error");
        }
    }

    function renderChatLocalClientOptions(errorMessage = "") {
        const select = $("chatLocalClientDevice");
        if (!select) return;
        const previous = select.value;
        select.replaceChildren(option("", "不使用本机客户端"));
        state.localClientDevices.filter((device) => device.state === "ACTIVE").forEach((device) => {
            select.append(option(device.deviceId, `${device.displayName} · ${localClientPlatformLabel(device.platform)}`));
        });
        if ([...select.options].some((item) => item.value === previous)) select.value = previous;
        const unavailable = Boolean(errorMessage);
        const hasDevice = select.options.length > 1;
        select.disabled = unavailable || !hasDevice || (!unifiedChat() && state.chatBusy);
        const note = $("chatLocalClientAvailability");
        if (note) {
            note.textContent = unavailable
                ? `本机客户端当前不可用：${errorMessage}`
                : hasDevice
                    ? "选择设备后会向本轮 Agent 开放所选能力；Run 结束后失效。"
                    : "当前账号还没有已配对设备，可前往“本机客户端”页面连接。";
        }
        syncChatLocalClientControls();
    }

    function syncChatLocalClientControls() {
        const selected = Boolean($("chatLocalClientDevice")?.value);
        [$("chatLocalClientMode"), ...document.querySelectorAll(".chat-local-client-categories input")].filter(Boolean)
            .forEach((control) => { control.disabled = !selected || (!unifiedChat() && state.chatBusy); });
        if (selected) clearReferencedProjectPaths();
        updateUnifiedProjectContext();
    }

    function selectedLocalClient() {
        const deviceId = $("chatLocalClientDevice")?.value || "";
        if (!deviceId) return null;
        const categories = [...document.querySelectorAll(".chat-local-client-categories input:checked")]
            .map((control) => control.value);
        if (!categories.length) throw new Error("请选择至少一种本机操作能力。");
        return {deviceId, mode: $("chatLocalClientMode")?.value || "ASK_ON_EFFECT", categories};
    }

    function renderChatConversations() {
        const container = $("chatConversationList");
        if (!container) return;
        if (unifiedChat() || hasWorkspaceSidebar()) {
            state.unifiedNavigation?.render();
            return;
        }
        if (chatUx.enabled()) $("chatCurrentAgent").textContent = state.agents.find(agent => agent.id === state.selectedAgentId)?.name || "请选择 Agent";
        container.replaceChildren();
        if (!state.selectedAgentId) {
            container.append(emptyState("请先选择可用 Agent。"));
            return;
        }
        if (!state.conversations.length) {
            container.append(emptyState("暂无会话，点击“新会话”或发送消息开始。"));
            return;
        }
        if (chatUx.enabled()) {
            const groups = chatConversationGroups(state.conversations, $("chatConversationSearch").value);
            $("chatConversationSearchHint").textContent = `仅查找已加载的 ${state.conversations.length} 个会话，最多加载 50 个。`;
            if (!groups.length) container.append(emptyState("没有匹配的已加载会话，请调整关键词。"));
            for (const [label, conversations] of groups) {
                container.append(element("h3", {className: "chat-date-group", text: label}));
                conversations.forEach(conversation => {
                    const button = element("button", {className: "chat-conversation-item", type: "button"});
                    const title = conversation.title || "新会话";
                    button.title = title;
                    button.classList.toggle("active", conversation.id === state.selectedConversationId);
                    if (conversation.id === state.selectedConversationId) button.setAttribute("aria-current", "true");
                    button.append(element("strong", {text: title}), element("span", {text: core.formatDateTime(conversation.updatedAt)}));
                    button.addEventListener("click", () => selectChatConversation(conversation.id)
                        .catch(error => setStatus($("chatFormStatus"), error.message, "error")));
                    container.append(button);
                });
            }
            return;
        }
        state.conversations.forEach((conversation) => {
            const button = element("button", {className: "chat-conversation-item", type: "button"});
            button.classList.toggle("active", conversation.id === state.selectedConversationId);
            const title = conversation.title || "新会话";
            button.append(
                element("strong", {text: title}),
                element("span", {text: core.formatDateTime(conversation.updatedAt)})
            );
            button.addEventListener("click", () => selectChatConversation(conversation.id));
            container.append(button);
        });
    }

    async function selectChatConversation(conversationId) {
        if (!conversationId || state.chatBusy) return;
        state.selectedConversationId = conversationId;
        chatUx.activate();
        renderChatConversations();
        closeChatSessionPanel();
        await loadChatMessages(state.selectedAgentId, conversationId);
    }

    async function createChatConversation() {
        if (unifiedChat()) return openUnifiedDraft(null);
        const agentId = $("chatAgentSelect")?.value;
        if (!agentId) {
            setStatus($("chatFormStatus"), "请先选择 Agent。", "error");
            return;
        }
        const session = sessionEpoch.capture();
        const created = await api.request(`/api/agents/${encodeURIComponent(agentId)}/conversations`, {
            method: "POST", body: JSON.stringify({workspaceSelection: {mode: "DEFAULT", workspaceId: null}})
        });
        if (!sessionEpoch.isCurrent(session) || state.selectedAgentId !== agentId) return;
        state.selectedAgentId = agentId;
        state.selectedConversationId = created.id;
        chatUx.activate();
        closeChatSessionPanel();
        await loadConversations(agentId);
        await loadChatMessages(agentId, created.id);
        setStatus($("chatFormStatus"), "新会话已创建。", "success");
    }

    async function loadChatMessages(agentId, conversationId) {
        const session = sessionEpoch.capture();
        const revision = chatLoadRevision.issue();
        const isCurrent = () => sessionEpoch.isCurrent(session) && chatLoadRevision.isCurrent(revision)
                && sameChat(agentId, conversationId);
        if (!isCurrent()) return false;
        if (!conversationId || !$("chatMessageList")) {
            state.pendingApprovals.clear();
            resetApprovalHistory();
            renderApprovalHistory();
            renderChatApprovals();
            return false;
        }
        if (chatUsesWorkspace()) await workspaceChoice.load(chatWorkspaceAgent(), conversationId);
        if (!isCurrent()) return false;
        const base = chatBase(agentId, conversationId);
        const options = chatOptions();
        // 查询结束前不开放发送，防止页面刷新时短暂绕过待审批发送锁。
        state.chatLoading = true;
        state.pendingApprovals.clear();
        resetApprovalHistory();
        const historyRevision = approvalHistoryRevision.issue();
        state.approvalHistoryBusy = true;
        renderApprovalHistory();
        renderChatApprovals();
        try {
            const [page, approvalPage, historyResult, activeRun, context] = await Promise.all([
                api.request(`${base}/messages?limit=200`, options),
                api.request(`${base}/approvals?status=PENDING`, options),
                // 历史读取失败不能伪装为空历史，也不影响已确认安全的待办发送状态。
                api.request(`${base}/approvals/history?limit=20`, options).then((page) => ({page}), (error) => ({error})),
                api.request(`${base}/active-run`, options),
                unifiedChat() ? api.request(base, options) : null
            ]);
            if (!isCurrent()) return false;
            if (context?.conversation) state.chatSource = context.conversation;
            state.chatRunStatuses = page?.runStatuses || {};
            const loadedMessages = Array.isArray(page?.items) ? page.items : [];
            state.chatMessages = loadedMessages;
            setActiveChatRun(activeRun || null);
            chatUx.reconcile(loadedMessages);
            renderChatMessages(loadedMessages);
            state.pendingApprovals = new Map((Array.isArray(approvalPage?.items) ? approvalPage.items : [])
                .map((approval) => [approval.approvalId, approval]));
            if (approvalHistoryRevision.isCurrent(historyRevision)) {
                state.approvalHistory = core.mergeApprovalHistory([], historyResult.page?.items || [], agentId, conversationId, unifiedChat());
                state.approvalHistoryCursor = historyResult.page?.nextCursor || "";
                state.approvalHistoryError = historyResult.error?.message || "";
                state.approvalHistoryBusy = false;
            }
            state.chatLoading = false;
            renderChatApprovals();
            scrollChatApprovalIntoView();
            renderApprovalHistory();
            if (typeof syncChatProjectOperations === "function") syncChatProjectOperations();
            return true;
        } catch (error) {
            if (!isCurrent()) return false;
            // 无法确认服务端状态时保持发送关闭，用户刷新后再建立权威状态。
            setStatus($("chatFormStatus"), `${error.message} 请刷新会话后重试。`, "error");
            state.approvalHistoryBusy = false;
            state.approvalHistoryError = "会话未能完整加载，请重新加载当前会话后查看审批历史。";
            renderApprovalHistory();
            throw error;
        }
    }

    function scrollChatApprovalIntoView() {
        const region = $("chatApprovalRegion");
        if (region && !region.hidden && state.pendingApprovals.size > 0) {
            // 审批区位于受限高度的消息面板底部；新待办到达时将其带入视口，避免暂停状态只表现为发送按钮禁用。
            region.scrollIntoView({block: "nearest"});
        }
    }

    function renderChatApprovals() {
        const region = $("chatApprovalRegion");
        const container = $("chatApprovalList");
        if (!region || !container) return;
        const approvals = [...state.pendingApprovals.values()].filter((approval) => approval.status === "PENDING"
            || state.approvalSubmissions.has(approval.approvalId)
            || state.approvalFeedback.get(approval.approvalId)?.phase === "UNKNOWN");
        const focused = document.activeElement;
        const focusedApproval = focused?.closest(".chat-approval-card")?.dataset.approvalId;
        const focusedId = focused?.id;
        region.hidden = approvals.length === 0;
        if ($("chatApprovalHeading")) {
            const pendingCount = approvals.filter((item) => item.status === "PENDING").length;
            $("chatApprovalHeading").textContent = pendingCount ? `待审批操作 · ${pendingCount} 项` : "审批处理记录";
        }
        container.replaceChildren();
        approvals.forEach((approval) => container.append(createApprovalCard(approval)));
        updateChatSendAvailability();
        // 流事件重绘卡片时保留键盘位置；控件变为禁用后将焦点交给同一请求的状态提示。
        if (focusedApproval) {
            const replacement = focusedId ? $(focusedId) : null;
            (replacement && !replacement.matches(":disabled") ? replacement : $(`approval-status-${focusedApproval}`))?.focus({preventScroll: true});
        }
    }

    function createApprovalCard(approval) {
        const submitting = state.approvalSubmissions.has(approval.approvalId);
        const feedback = state.approvalFeedback.get(approval.approvalId);
        const ui = core.approvalUiState(approval, feedback?.phase);
        const card = element("article", {className: "chat-approval-card"});
        card.dataset.approvalId = approval.approvalId;
        card.dataset.status = approval.status;
        card.setAttribute("aria-busy", String(submitting));
        const title = element("div", {className: "chat-approval-card-title"});
        title.append(
            element("strong", {text: ui.label}),
            element("span", {text: `发起人：${approval.requestedByDisplayName || "—"} · 过期：${core.formatDateTime(approval.expiresAt)}`})
        );
        if (unifiedChat() && approval.agentId) {
            const agent = state.agents.find(item => item.id === approval.agentId);
            title.append(element("span", {text: `运行 Agent：${agent?.name || shortIdentifier(approval.agentId)}`}));
        }
        card.append(title);
        const explanation = element("p", {className: "chat-approval-explanation", text: ui.message});
        card.append(explanation);
        const form = element("form", {className: "chat-approval-form"});
        const items = Array.isArray(approval.items) ? approval.items : [];
        const choices = new Map(approvalDrafts.read(approval).map((item) => [item.itemId, item.decision]));
        const details = element("details", {className: "chat-approval-details"});
        details.open = !ui.terminal;
        details.append(element("summary", {text: ui.terminal ? `查看 ${items.length} 项调用与决定` : `核对 ${items.length} 项调用参数`}),
            element("p", {className: "chat-approval-call", text: `运行编号：${approval.runId || "—"}`}));
        items.forEach((item) => details.append(createApprovalItem(approval,
            {...item, decision: item.decision || choices.get(item.itemId)}, submitting || !ui.editable)));
        form.append(details);
        const actions = element("div", {className: "chat-approval-actions"});
        if (approval.canDecide && approval.status === "PENDING" && feedback?.phase !== "UNKNOWN") {
            const selectionSummary = element("p", {className: "chat-approval-selection"});
            selectionSummary.id = `approval-selection-${approval.approvalId}`;
            selectionSummary.setAttribute("role", "status");
            selectionSummary.setAttribute("aria-live", "polite");
            const submit = element("button", {className: "button primary compact", type: "submit"});
            submit.setAttribute("aria-describedby", selectionSummary.id);
            submit.id = `approval-submit-${approval.approvalId}`;
            const updateChoices = () => {
                const decisions = collectApprovalChoices(approval, form);
                approvalDrafts.write(approval, decisions);
                updateApprovalSubmitAvailability(approval, decisions, submit, selectionSummary, submitting);
                if (submitting) submit.textContent = ui.label;
            };
            if (items.length > 1) {
                for (const [decision, label] of [["APPROVE", "全部选为允许"], ["DENY", "全部选为拒绝"]]) {
                    const button = element("button", {className: "button ghost compact", type: "button", text: label});
                    button.disabled = submitting;
                    button.addEventListener("click", () => { setApprovalChoices(form, decision); updateChoices(); });
                    actions.append(button);
                }
                form.append(element("p", {className: "chat-approval-batch-note", text: "批量按钮仅更改选择，不会提交；请核对下方汇总后再确认。"}));
            }
            form.addEventListener("change", updateChoices);
            form.append(selectionSummary);
            actions.append(submit);
            updateChoices();
            form.addEventListener("submit", (event) => {
                event.preventDefault();
                const interactionSession = sessionEpoch.capture();
                submitApprovalDecision(approval, form).catch((error) => {
                    if (!sessionEpoch.isCurrent(interactionSession) || !sameChat(approval.agentId, approval.conversationId)) return;
                    const previous = state.approvalFeedback.get(approval.approvalId);
                    state.approvalFeedback.set(approval.approvalId, {phase: previous?.phase === "UNKNOWN" ? "UNKNOWN" : "ERROR", message: error.message, tone: "error"});
                    // 404 权威查询可能已经移除卡片，此时仍需在会话区域保留可读错误和错误编号。
                    if (!state.pendingApprovals.has(approval.approvalId)) setStatus($("chatFormStatus"), error.message, "error");
                    renderChatApprovals();
                });
            });
        } else if (ui.terminal) {
            actions.append(element("p", {className: "chat-approval-readonly", text: `决定时间：${core.formatDateTime(approval.decidedAt)}`}));
        }
        if (!submitting && (!ui.editable || feedback?.phase === "ERROR")) {
            const refresh = element("button", {className: "button ghost compact", type: "button", text: "刷新审批状态"});
            refresh.id = `approval-refresh-${approval.approvalId}`;
            refresh.addEventListener("click", () => refreshApprovalFromCard(approval));
            actions.append(refresh);
        }
        form.append(actions);
        card.append(form);
        const status = element("p", {className: "form-status chat-approval-status", text: feedback?.message || ""});
        status.id = `approval-status-${approval.approvalId}`;
        status.tabIndex = -1;
        status.dataset.tone = feedback?.tone || "neutral";
        status.setAttribute("role", feedback?.tone === "error" ? "alert" : "status");
        status.setAttribute("aria-live", feedback?.tone === "error" ? "assertive" : "polite");
        card.append(status);
        return card;
    }

    function createApprovalItem(approval, item, disabled) {
        const fieldset = element("fieldset", {className: "chat-approval-item"});
        fieldset.dataset.itemId = item.itemId;
        fieldset.disabled = disabled || !approval.canDecide || approval.status !== "PENDING";
        const legend = element("legend");
        legend.append(
            element("strong", {text: item.toolName || "未命名工具"}),
            element("span", {className: "risk-badge chat-approval-risk", text: item.riskLevel || "HIGH"})
        );
        const callId = element("p", {className: "chat-approval-call", text: `调用标识：${item.toolCallId || "—"}`});
        const summaryLabel = element("p", {className: "chat-approval-parameter-label", text: "调用参数（已脱敏，仅供核对，不可编辑）"});
        const summary = element("pre", {className: "chat-approval-summary", text: item.inputSummary || "未提供可展示参数。"});
        const choices = element("div", {className: "chat-approval-decisions"});
        const needsProjectPreview = unifiedChat() && state.chatProject
            && /^(?:client_)?project_/.test(item.toolName || "");
        let approve;
        [
            ["APPROVE", "允许本次调用"],
            ["DENY", "拒绝本次调用"]
        ].forEach(([value, label]) => {
            const wrapper = element("label");
            const input = element("input", {type: "radio", value});
            input.id = `approval-choice-${approval.approvalId}-${item.itemId}-${value}`;
            input.name = `approval-${approval.approvalId}-${item.itemId}`;
            input.dataset.itemId = item.itemId;
            if (value === "APPROVE") {
                approve = input;
                input.disabled = Boolean(needsProjectPreview);
            }
            if (item.decision === value && !input.disabled) input.checked = true;
            wrapper.append(input, document.createTextNode(label));
            choices.append(wrapper);
        });
        fieldset.append(legend, callId, summaryLabel, summary);
        if (needsProjectPreview && !fieldset.disabled) appendUnifiedProjectPreview(fieldset, approval, item, approve);
        fieldset.append(choices);
        return fieldset;
    }

    function appendUnifiedProjectPreview(fieldset, approval, item, approve) {
        const project = state.chatProject;
        const development = window.CmAgentProjectDevelopment;
        const devices = window.CmAgentClientProjects;
        const reference = development?.operationReference(item.inputSummary);
        const disclosure = item.toolName === "project_model_disclosure";
        const command = ["project_run_command", "client_project_run_command"].includes(item.toolName);
        const change = ["project_apply_changes", "client_project_apply_changes"].includes(item.toolName);
        const message = element("p", {className: "field-help", text: "核对精确预览后才能选择允许。"});
        const preview = element("div", {className: "project-exact-preview"});
        const button = element("button", {type: "button", className: "button ghost compact", text: "读取精确预览"});
        const checked = element("input", {type: "checkbox"});
        checked.disabled = true;
        const label = element("label");
        label.append(checked, document.createTextNode("我已核对精确预览"));
        const valid = () => fieldset.isConnected && sameChat(approval.agentId, approval.conversationId)
            && state.pendingApprovals.get(approval.approvalId)?.version === approval.version;
        checked.addEventListener("change", () => {
            approve.disabled = checked.disabled || !checked.checked || !valid();
            if (approve.disabled) approve.checked = false;
        });
        button.disabled = !disclosure && !(reference && (command || change));
        if (button.disabled) message.textContent = "此操作缺少可核验的精确预览，可以选择拒绝。";
        button.addEventListener("click", async () => {
            if (!valid()) return;
            button.disabled = true;
            checked.disabled = true;
            checked.checked = false;
            approve.disabled = true;
            approve.checked = false;
            preview.replaceChildren();
            fieldset.dispatchEvent(new Event("change", {bubbles: true}));
            try {
                if (disclosure) {
                    const detail = item.preview;
                    if (typeof detail?.targetModel !== "string" || !detail.targetModel.trim()
                            || !Array.isArray(detail.fragments) || !detail.fragments.length
                            || !detail.fragments.every(value => typeof value === "string" && value.length)) {
                        throw new Error("项目片段预览未就绪，请刷新后核对。");
                    }
                    preview.append(element("p", {text: `目标模型：${detail.targetModel}`}),
                        ...detail.fragments.map(text => element("pre", {text})));
                } else {
                    const id = encodeURIComponent(project.id), run = encodeURIComponent(approval.runId);
                    const operation = encodeURIComponent(reference.operationId);
                    const url = project.source === "client"
                        ? `/api/client-projects/${id}/${command ? "commands" : "changes"}/${operation}${command ? "/preview" : ""}`
                        : `/api/projects/${id}/runs/${run}/${command ? "commands" : "changes"}/${operation}${command ? "?preview=true" : ""}`;
                    const value = await api.request(url, chatOptions({}, project));
                    if (!valid()) return;
                    const exact = project.source === "client"
                        ? command ? devices?.canApproveCommand(reference, value, development) : devices?.canApproveChange(reference, value, development)
                        : development.matchesPreview(reference, value) && development.completePreview(value, command);
                    if (!exact) throw new Error("操作版本、摘要或精确预览不一致，不能允许。");
                    if (project.source === "client" && command) preview.append(element("pre", {text: JSON.stringify(value.preview, null, 2)}));
                    else development.renderExactPreview(document, preview, value, command);
                }
                if (valid()) {
                    checked.disabled = false;
                    message.textContent = "预览与本次审批一致。核对后勾选确认。";
                }
            } catch (error) {
                if (valid()) message.textContent = error.message;
            } finally {
                if (valid()) button.disabled = false;
            }
        });
        fieldset.append(button, message, preview, label);
    }

    function setApprovalChoices(form, decision) {
        form.querySelectorAll(`input[type="radio"][value="${decision}"]`).forEach((input) => {
            if (!input.disabled) input.checked = true;
        });
    }

    function collectApprovalChoices(approval, form) {
        return (approval.items || []).map((item) => {
            const selected = form.querySelector(`input[data-item-id="${item.itemId}"]:checked`);
            return selected && !selected.disabled ? {itemId: item.itemId, decision: selected.value} : null;
        }).filter(Boolean);
    }

    function updateApprovalSubmitAvailability(approval, decisions, submit, summary, submitting) {
        const selection = core.summarizeApprovalChoices(approval.items, decisions);
        summary.dataset.ready = String(selection.ready);
        summary.textContent = selection.ready
            ? `已选择 ${selection.selected}/${selection.total} 项 · 允许 ${selection.approved} 项 · 拒绝 ${selection.denied} 项`
            : `请为每项选择允许或拒绝（已选择 ${selection.selected}/${selection.total} 项）`;
        submit.disabled = submitting || !selection.ready;
        submit.textContent = submitting ? "正在提交决定…" : selection.submitLabel;
    }

    async function submitApprovalDecision(approval, form) {
        if (state.approvalSubmissions.has(approval.approvalId)) return;
        const session = sessionEpoch.capture();
        const isCurrent = () => sessionEpoch.isCurrent(session) && sameChat(approval.agentId, approval.conversationId);
        if (!isCurrent()) return;
        const decisions = collectApprovalChoices(approval, form);
        const payload = core.buildApprovalDecisionPayload(approval, decisions);
        state.approvalSubmissions.add(approval.approvalId);
        state.approvalFeedback.set(approval.approvalId, {phase: "SUBMITTING", message: "正在提交审批决定，请勿重复点击。"});
        renderChatApprovals();
        $(`approval-status-${approval.approvalId}`)?.focus({preventScroll: true});
        const streamMessage = appendChatStreamingMessage();
        const streamText = typeof createStreamTextAccumulator === "function"
            ? createStreamTextAccumulator()
            : {
                text: "",
                append(payload) {
                    const chunk = typeof payload === "string" ? payload : String(payload?.delta || "");
                    this.text += chunk;
                    return chunk ? this.text : "";
                }
            };
        const streamRenderer = typeof createStreamingMarkdownRenderer === "function"
            ? createStreamingMarkdownRenderer(streamMessage.output, () => {
                if (isCurrent()) scrollChatToBottom();
            })
            : {
                update(source) { renderMarkdown(streamMessage.output, source, {streaming: true}); },
                flush() {},
                cancel() {}
            };
        let completed = false;
        let completedRun = null;
        let nextApproval = null;
        let decisionAccepted = false;
        try {
            await api.stream(`${approvalPath(approval)}/decision/stream`, chatOptions({
                method: "POST",
                body: JSON.stringify(payload)
            }), (event) => {
                if (event.type === "approval-decision") {
                    decisionAccepted = true;
                    approvalDrafts.remove(approval.approvalId);
                    if (isCurrent()) {
                        setActiveChatRun({id: event.data?.runId || approval.runId, agentId: approval.agentId, status: "RUNNING"});
                        state.pendingApprovals.set(approval.approvalId, {...approval, ...event.data, canDecide: false,
                            items: approval.items.map((item) => ({...item, decision: payload.decisions.find((choice) => choice.itemId === item.itemId)?.decision}))});
                        state.approvalFeedback.set(approval.approvalId, {phase: "RESUMING", message: "决定已接受，正在处理原运行；无需再次提交。"});
                        renderChatApprovals();
                    }
                } else if (event.type === "delta") {
                    const updated = streamText.append(event.data);
                    if (updated && isCurrent()) streamRenderer.update(updated);
                } else if (event.type === "progress") {
                    if (isCurrent()) renderChatProgress(streamMessage, event.data);
                } else if (event.type === "approval-required") {
                    streamRenderer.flush();
                    nextApproval = event.data;
                } else if (event.type === "completed") {
                    streamRenderer.flush();
                    completed = true;
                    completedRun = event.data?.run;
                } else if (event.type === "error") {
                    streamRenderer.flush();
                    throw streamEventError(event.data, "审批恢复失败");
                }
            });
            if (!completed && !nextApproval) {
                throw new Error("审批恢复未返回最终状态，请刷新会话确认。");
            }
            if (isCurrent()) {
                await refreshChatNavigation(approval.agentId);
                await refreshApprovalState(approval, isCurrent);
                if (isCurrent()) {
                    state.approvalFeedback.set(approval.approvalId, {phase: "DONE",
                        message: nextApproval ? "本次决定已处理，运行又提出了新的调用，请继续核对新审批。"
                            : completedRun?.status === "FAILED" ? core.chatRunOutcome(completedRun).message
                                : "本次审批流程已结束，执行结果请查看会话回答或运行记录。",
                        tone: nextApproval ? "neutral" : core.chatRunOutcome(completedRun).tone});
                    // 完整拒绝可能没有assistant正文且审批卡已移入历史，不能依赖正文刷新清除旧暂停提示。
                    // 终态来自服务端SSE；刷新后的主体/会话复核防止迟到结果改写其他页面。
                    if (nextApproval) setStatus($("chatFormStatus"), "运行已暂停，请处理新的高风险工具审批。", "neutral");
                    else showChatRunOutcome({...completedRun, runId: completedRun?.runId || approval.runId});
                }
            }
        } catch (error) {
            if (isCurrent()) {
                try {
                    await refreshApprovalState(approval, isCurrent);
                } catch {
                    if (isCurrent()) {
                        // 网络结果不确定时禁止盲目重试；下一次页面刷新再查询服务端权威状态。
                        state.pendingApprovals.set(approval.approvalId, {...approval, canDecide: false});
                        state.chatLoading = true;
                        state.approvalFeedback.set(approval.approvalId, {phase: "UNKNOWN"});
                        error.message += " 无法确认审批状态，请刷新页面后再操作。";
                    }
                }
            }
            if (decisionAccepted) {
                error.message = `${error.message} 决定已经被服务端接受，请勿重复提交。`;
            }
            throw error;
        } finally {
            streamRenderer.cancel();
            state.approvalSubmissions.delete(approval.approvalId);
            streamMessage.article.remove();
            if (isCurrent()) renderChatApprovals();
        }
    }

    // 此操作只查询 GET，不重放决定；查询失败继续锁定，避免把断线误当作服务端未接收。
    async function refreshApprovalFromCard(approval) {
        if (state.approvalSubmissions.has(approval.approvalId)) return;
        const session = sessionEpoch.capture();
        const isCurrent = () => sessionEpoch.isCurrent(session) && sameChat(approval.agentId, approval.conversationId);
        if (!isCurrent()) return;
        state.approvalSubmissions.add(approval.approvalId);
        state.approvalFeedback.set(approval.approvalId, {phase: "CHECKING", message: "正在查询服务端权威状态…"});
        renderChatApprovals();
        try {
            await refreshApprovalState(approval, isCurrent);
            if (isCurrent()) {
                state.approvalFeedback.delete(approval.approvalId);
                if (!state.pendingApprovals.has(approval.approvalId)
                        && !state.approvalHistory.some((item) => item.approvalId === approval.approvalId)) {
                    setStatus($("chatFormStatus"), "该审批不存在或已不可访问，已刷新当前会话。", "neutral");
                }
            }
        } catch (error) {
            if (isCurrent()) {
                state.chatLoading = true;
                state.pendingApprovals.set(approval.approvalId, {...approval, canDecide: false});
                state.approvalFeedback.set(approval.approvalId, {phase: "UNKNOWN", message: `${error.message} 未确认结果前不会重新提交决定。`, tone: "error"});
            }
        } finally {
            state.approvalSubmissions.delete(approval.approvalId);
            if (isCurrent()) renderChatApprovals();
        }
    }

    async function refreshApprovalState(approval, isCurrent) {
        if (!isCurrent()) return;
        await loadChatMessages(approval.agentId, approval.conversationId);
        if (!isCurrent()) return;
        try {
            const authoritative = await api.request(approvalPath(approval), chatOptions());
            if (isCurrent()) {
                if (authoritative.status === "PENDING") {
                    state.pendingApprovals.set(approval.approvalId, authoritative);
                } else {
                    state.pendingApprovals.delete(approval.approvalId);
                    state.approvalHistory = core.mergeApprovalHistory(state.approvalHistory, [authoritative], approval.agentId, approval.conversationId, unifiedChat());
                }
            }
        } catch (error) {
            if (error.status !== 404) throw error;
            if (isCurrent()) {
                state.pendingApprovals.delete(approval.approvalId);
                state.approvalHistory = state.approvalHistory.filter((item) => item.approvalId !== approval.approvalId);
            }
        }
        if (isCurrent()) { renderChatApprovals(); renderApprovalHistory(); }
    }

    function resetApprovalHistory() {
        approvalHistoryRevision.invalidate();
        state.approvalHistory = [];
        state.approvalHistoryCursor = "";
        state.approvalHistoryBusy = false;
        state.approvalHistoryError = "";
    }

    // 分页失败保留已加载记录和原游标；只在当前会话与加载代次仍一致时更新页面。
    async function loadApprovalHistory(older = false) {
        if (state.approvalHistoryBusy || !state.selectedConversationId || (older && !state.approvalHistoryCursor)) return;
        const agentId = state.selectedAgentId;
        const conversationId = state.selectedConversationId;
        const session = sessionEpoch.capture();
        const revision = approvalHistoryRevision.issue();
        const isCurrent = () => sessionEpoch.isCurrent(session) && approvalHistoryRevision.isCurrent(revision)
            && sameChat(agentId, conversationId);
        const cursor = older ? state.approvalHistoryCursor : "";
        state.approvalHistoryBusy = true;
        state.approvalHistoryError = "";
        renderApprovalHistory();
        try {
            const base = `${chatBase(agentId, conversationId)}/approvals/history`;
            const page = await api.request(core.buildCursorPath(base, 20, cursor), chatOptions());
            if (!isCurrent()) return;
            state.approvalHistory = core.mergeApprovalHistory(older ? state.approvalHistory : [], page.items || [], agentId, conversationId, unifiedChat());
            state.approvalHistoryCursor = page.nextCursor || "";
        } catch (error) {
            if (isCurrent()) state.approvalHistoryError = error.message;
        } finally {
            if (isCurrent()) { state.approvalHistoryBusy = false; renderApprovalHistory(); }
        }
    }

    function renderApprovalHistory() {
        const region = $("chatApprovalHistoryRegion");
        const list = $("chatApprovalHistoryList");
        const messages = $("chatMessageList");
        if (!region || !list || !messages) return;
        region.hidden = !state.selectedConversationId;
        const openedRuns = new Set([...document.querySelectorAll(".chat-approval-history-run[open]")].map((node) => node.dataset.runId));
        messages.querySelectorAll(".chat-approval-history-inline").forEach((node) => node.remove());
        list.replaceChildren();
        const anchors = [...messages.querySelectorAll(".chat-message[data-run-id]")].reverse();
        let unlinked = 0;
        for (const group of core.groupApprovalHistory(state.approvalHistory)) {
            const node = createApprovalHistoryGroup(group);
            node.open = openedRuns.has(group.runId);
            const anchor = anchors.find((message) => message.dataset.runId === group.runId);
            if (anchor) {
                node.classList.add("chat-approval-history-inline");
                anchor.append(node);
            } else {
                unlinked += group.items.length;
                list.append(node);
            }
        }
        $("chatApprovalHistorySummary").textContent = state.approvalHistory.length
            ? `已加载 ${state.approvalHistory.length} 条审批，${state.approvalHistory.length - unlinked} 条位于对应消息下方。${unlinked ? `另有 ${unlinked} 条对应消息不在当前窗口，展示如下。` : ""}`
            : state.approvalHistoryBusy ? "正在读取审批历史…"
                : state.approvalHistoryError ? "审批历史暂时不可用，可重试；这不表示没有历史记录。" : "当前会话暂无已处理审批。";
        const more = $("loadMoreApprovalHistoryBtn");
        if (more) { more.hidden = !state.approvalHistoryCursor; more.disabled = state.approvalHistoryBusy; }
        const refresh = $("refreshApprovalHistoryBtn");
        if (refresh) { refresh.disabled = state.approvalHistoryBusy; refresh.textContent = state.approvalHistoryError ? "重试加载历史" : "刷新记录"; }
        setStatus($("chatApprovalHistoryStatus"), state.approvalHistoryError, "error");
        if (chatUx.enabled()) {
            const toggle = $("chatApprovalHistoryToggle");
            toggle.textContent = state.approvalHistory.length ? `审批历史 · ${state.approvalHistory.length} 条` : "审批历史";
            const expanded = toggle.getAttribute("aria-expanded") === "true";
            $("chatApprovalHistoryBody").hidden = !expanded && !state.approvalHistoryError;
            region.classList.toggle("is-empty", !state.approvalHistory.length && !state.approvalHistoryError);
            if (state.approvalHistoryError) toggle.setAttribute("aria-expanded", "true");
            if (!state.approvalHistory.length && !state.approvalHistoryError && !expanded) {
                $("chatApprovalHistorySummary").textContent = state.approvalHistoryBusy ? "正在读取审批历史…" : "暂无已处理审批";
            }
        }
    }

    // 独立只读渲染器不复用决定表单，历史记录即使携带 canDecide=true 也不显示操作控件。
    function createApprovalHistoryGroup(group) {
        const details = element("details", {className: "chat-approval-history-run"});
        details.dataset.runId = group.runId;
        details.append(element("summary", {text: `审批记录 · ${group.items.length} 次确认 · 运行 ${shortIdentifier(group.runId)}`}));
        details.append(element("p", {className: "chat-approval-call", text: `运行编号：${group.runId}。审批允许不等于工具执行成功。`}));
        for (const approval of group.items) {
            const entry = element("article", {className: "chat-approval-history-entry"});
            entry.dataset.approvalId = approval.approvalId;
            entry.append(element("strong", {text: `${core.approvalUiState(approval).label} · ${core.formatDateTime(approval.decidedAt)}`}),
                element("p", {className: "chat-approval-call", text: `发起人：${approval.requestedByDisplayName || "—"} · 审批人：${approval.decidedByDisplayName || "—"} · 审批编号：${approval.approvalId}`}));
            for (const item of approval.items || []) {
                const call = element("details", {className: "chat-approval-history-item"});
                const decision = item.decision === "APPROVE" ? "已允许" : item.decision === "DENY" ? "已拒绝" : "未作决定";
                call.append(element("summary", {text: `${item.toolName || "未命名工具"} · ${decision}`}),
                    element("p", {className: "chat-approval-call", text: `调用标识：${item.toolCallId || "—"} · 调用参数（已脱敏）`}),
                    element("pre", {className: "chat-approval-summary", text: item.inputSummary || "未提供可展示参数。"}));
                entry.append(call);
            }
            details.append(entry);
        }
        return details;
    }

    function streamEventError(data, fallback) {
        const code = data?.code ? `（错误码：${data.code}）` : "";
        const errorId = data?.errorId ? `（错误编号：${data.errorId}）` : "";
        return new Error(`${data?.message || fallback}${code}${errorId}`);
    }

    function shortIdentifier(value) {
        const text = String(value || "—");
        return text.length > 8 ? text.slice(0, 8) : text;
    }

    function renderChatMessages(messages) {
        const container = $("chatMessageList");
        if (!container) return;
        const reading = chatUx.captureReading();
        container.replaceChildren();
        const conversation = unifiedChat() ? state.chatSource : state.conversations.find((item) => item.id === state.selectedConversationId);
        $("chatConversationTitle").textContent = conversation?.title || "当前会话";
        $("chatConversationTitle").title = conversation?.title || "当前会话";
        state.chatMessages = Array.isArray(messages) ? messages : [];
        if ($("chatExportMarkdownBtn")) $("chatExportMarkdownBtn").disabled = !state.chatMessages.length;
        if (!messages.length) {
            renderChatWelcome("当前会话还没有消息，输入问题开始聊天。", false);
            if (reading) chatUx.restoreReading(reading);
            return;
        }
        const lastByRun = new Map(messages.filter(message => message.runId).map(message => [message.runId, message]));
        messages.forEach((message) => {
            container.append(createChatMessage(message));
            // 失败可能完全没有 assistant 消息；提示属于运行反馈，不伪造回答或写入模型上下文。
            if (message === lastByRun.get(message.runId) && state.chatRunStatuses[message.runId] === "FAILED") {
                container.append(createChatRunFailure(message.runId));
            }
        });
        if (reading) chatUx.restoreReading(reading);
        else scrollChatToBottom();
    }

    function showChatRunOutcome(run) {
        const outcome = core.chatRunOutcome(run);
        setStatus($("chatFormStatus"), outcome.message, outcome.tone);
        if (run?.status === "FAILED") {
            const runId = run.runId || run.id;
            const container = $("chatMessageList");
            if (container && runId && ![...container.querySelectorAll(".chat-run-failure")].some(note => note.dataset.runId === runId)) {
                container.append(createChatRunFailure(runId));
            }
            container?.querySelectorAll(".chat-run-failure").forEach(note => {
                if (note.dataset.runId !== runId) return;
                note.querySelector("p").textContent = outcome.message;
                note.querySelector("button").hidden = true;
            });
        }
    }

    function createChatRunFailure(runId) {
        const note = element("section", {className: "chat-run-failure"});
        note.dataset.runId = runId;
        note.setAttribute("aria-label", "本轮运行失败");
        const message = element("p", {text: core.chatRunOutcome({runId, status: "FAILED"}).message});
        message.setAttribute("role", "status");
        const details = element("button", {className: "button ghost compact", type: "button", text: "查看失败原因"});
        const agentId = state.selectedAgentId, conversationId = state.selectedConversationId, session = sessionEpoch.capture();
        const isCurrent = () => sessionEpoch.isCurrent(session) && sameChat(agentId, conversationId) && note.isConnected;
        // 历史消息只有状态；按需 GET 原运行避免为每条历史失败批量请求，也绝不重放消息或工具。
        details.addEventListener("click", async () => {
            details.disabled = true;
            try {
                if (!isCurrent()) return;
                const run = await api.request(`${chatBase(agentId, conversationId)}/runs/${encodeURIComponent(runId)}`, chatOptions());
                if (!isCurrent()) return;
                message.textContent = core.chatRunOutcome({...run, id: runId}).message;
                details.hidden = true;
            } catch (error) {
                if (isCurrent()) {
                    message.textContent = `本轮运行失败（运行编号：${runId}）。失败详情暂时无法读取：${error.message}`;
                    details.textContent = "重新读取原因";
                }
            } finally {
                if (isCurrent()) details.disabled = false;
            }
        });
        note.append(message, details);
        return note;
    }

    function renderChatWelcome(message, replace = true, view = "empty") {
        const container = $("chatMessageList");
        if (!container) return;
        if (replace) container.replaceChildren();
        const title = unifiedChat() ? state.chatSource?.title || (state.selectedConversationId ? "当前会话"
            : state.chatProject ? "新项目会话" : "新会话")
            : chatUx.enabled() && state.selectedConversationId
            ? state.conversations.find(item => item.id === state.selectedConversationId)?.title || "当前会话"
            : state.selectedConversationId ? "当前会话" : "请选择会话";
        $("chatConversationTitle").textContent = title;
        if (chatUx.enabled()) $("chatConversationTitle").title = title;
        state.chatMessages = [];
        if ($("chatExportMarkdownBtn")) $("chatExportMarkdownBtn").disabled = true;
        const welcome = element("div", {className: "chat-welcome"});
        if (unifiedChat()) {
            const titles = {empty: "今天，想推进什么？", loading: "正在读取会话", unavailable: "暂时无法打开会话"};
            const mark = element("span", {className: "v3-chat-welcome-mark"});
            mark.setAttribute("aria-hidden", "true");
            welcome.dataset.view = view;
            if (view === "empty") welcome.append(mark);
            welcome.append(element("h2", {className: "v3-chat-welcome-title", text: titles[view]}));
            if (message) welcome.append(element("p", {text: message}));
            if (view === "empty") appendChatStarters(welcome);
        } else {
            welcome.append(
                element("span", {className: "runs-detail-mark", text: "◌"}),
                element("h3", {text: "开始一段会话"}),
                element("p", {text: message})
            );
        }
        container.append(welcome);
    }

    function appendChatStarters(welcome) {
        const starters = element("div", {className: "v3-chat-starters"});
        const prompts = state.chatProject ? [
            ["梳理项目结构", "梳理当前项目的目录和模块，指出从哪里开始阅读。"],
            ["列出任务步骤", "帮我把当前任务拆成几个可执行步骤，列出需要确认的前提。"],
            ["整理本地启动清单", "根据当前项目可用的资料整理本地启动检查清单。"]
        ] : [
            ["梳理问题", "帮我梳理接下来的问题，指出需要先明确的信息。"],
            ["列出任务步骤", "帮我把接下来的任务拆成几个可执行步骤。"],
            ["整理检查清单", "帮我把接下来的要求整理成一份检查清单。"]
        ];
        for (const [label, prompt] of prompts) {
            const button = element("button", {className: "button ghost compact", type: "button", text: label});
            button.addEventListener("click", () => {
                const input = $("chatInput");
                if (!input || input.disabled) return;
                // 用户已有内容时保留原稿。起步提示只填入输入框，发送仍由用户触发。
                input.value = input.value.trim() ? `${input.value}\n${prompt}` : prompt;
                input.dispatchEvent(new Event("input", {bubbles: true}));
                input.focus();
            });
            starters.append(button);
        }
        welcome.append(starters);
    }

    function createChatMessage(message) {
        const isUser = message.role === "USER";
        const article = element("article", {className: `chat-message ${isUser ? "chat-message-user" : "chat-message-agent"}`});
        if (chatUx.enabled()) article.dataset.messageKey = chatMessageIdentity(message);
        if (message.runId) article.dataset.runId = message.runId;
        const label = isUser ? "你" : (message.senderName || "Agent");
        article.append(element("p", {className: "chat-message-label", text: label}));
        const bubble = element("div", {className: "chat-message-bubble"});
        const blocks = Array.isArray(message.contentBlocks) ? message.contentBlocks : [];
        appendChatBlocks(bubble, blocks);
        if (!blocks.length) bubble.append(element("p", {text: "消息内容为空。"}));
        article.append(bubble);
        if (chatUx.enabled() && !isUser && chatMessageText(message)) {
            const actions = element("div", {className: "chat-message-actions"});
            const copy = element("button", {className: "button ghost compact", type: "button", text: "复制正文"});
            const feedback = element("span", {className: "chat-copy-status"});
            feedback.setAttribute("role", "status");
            copy.addEventListener("click", () => chatUx.copyText(chatMessageText(message), copy, feedback));
            actions.append(copy);
            if (typeof createRegenerateButton === "function") {
                const regenerateBtn = createRegenerateButton(message);
                if (regenerateBtn) actions.append(regenerateBtn);
            }
            actions.append(feedback);
            article.append(actions);
            bubble.querySelectorAll(".markdown-code-block").forEach(block => {
                const codeCopy = element("button", {className: "button ghost compact chat-code-copy", type: "button", text: "复制代码"});
                const codeStatus = element("span", {className: "chat-copy-status"});
                codeStatus.setAttribute("role", "status");
                codeCopy.addEventListener("click", () => chatUx.copyText(block.querySelector("code").textContent, codeCopy, codeStatus));
                block.append(codeCopy, codeStatus);
            });
        } else if (chatUx.enabled() && isUser && chatMessageText(message) && typeof createEditResendButton === "function") {
            const actions = element("div", {className: "chat-message-actions"});
            actions.append(createEditResendButton(message));
            article.append(actions);
        }
        if (state.chatRunStatuses[message.runId] === "CANCELLED") {
            article.append(element("p", {className: "chat-stopped-note", text: isUser
                ? "本轮已停止" : "本轮已停止，回答可能不完整"}));
        }
        if (!isUser && message.runId && state.selectedAgentId && artifactManager) {
            const files = element("section");
            article.append(files);
            artifactManager.mount(files, `/api/agents/${encodeURIComponent(state.selectedAgentId)}/runs/${encodeURIComponent(message.runId)}/artifacts`, {hideEmpty: true});
        }
        return article;
    }

    function appendChatBlocks(container, blocks) {
        let traceBlocks = [];
        const flushTrace = () => {
            if (!traceBlocks.length) return;
            container.append(createChatExecutionTrace(traceBlocks));
            traceBlocks = [];
        };
        blocks.forEach((block) => {
            if (block.type === "TEXT") {
                flushTrace();
                const output = element("div", {className: "markdown-output"});
                renderMarkdown(output, String(block.text || ""));
                container.append(output);
            } else if (["THINKING", "TOOL_USE", "TOOL_RESULT"].includes(block.type)) {
                traceBlocks.push(block);
            }
        });
        flushTrace();
    }

    function createChatExecutionTrace(blocks) {
        const trace = element("details", {className: "chat-execution-trace"});
        const grouped = groupChatExecutionBlocks(blocks);
        const summary = element("summary", {
            text: `执行过程 · ${grouped.length} 个步骤 · 已完成`
        });
        const body = element("div", {className: "chat-execution-body"});
        grouped.forEach((step) => body.append(renderChatExecutionStep(step)));
        trace.append(summary, body);
        return trace;
    }

    function groupChatExecutionBlocks(blocks) {
        const steps = [];
        const tools = new Map();
        blocks.forEach((block, index) => {
            if (block.type === "THINKING") {
                steps.push({kind: "thinking", order: index, content: String(block.text || "")});
                return;
            }
            const callId = String(block.toolCallId || `tool-${index}`);
            let step = tools.get(callId);
            if (!step) {
                step = {
                    kind: "tool", order: index, callId, toolName: "未命名 Tool",
                    input: "", output: "", status: "", durationMillis: null
                };
                tools.set(callId, step);
                steps.push(step);
            }
            if (block.type === "TOOL_USE") {
                step.toolName = block.toolName || step.toolName;
                step.input = String(block.text || "");
            } else if (block.type === "TOOL_RESULT") {
                step.output = String(block.text || "");
                step.status = block.status || step.status;
                step.durationMillis = block.durationMillis ?? step.durationMillis;
            }
        });
        return steps.sort((left, right) => left.order - right.order);
    }

    function renderChatExecutionStep(step) {
        const section = element("section", {className: `chat-execution-step chat-execution-${step.kind}`});
        const heading = element("div", {className: "chat-execution-step-heading"});
        if (step.kind === "thinking") {
            heading.append(
                element("strong", {text: "思考过程"}),
                element("span", {text: "模型提供 · 已完成"})
            );
            const content = element("div", {className: "chat-thinking-content markdown-output"});
            renderMarkdown(content, step.content);
            section.append(heading, content);
            return section;
        }
        heading.append(
            element("strong", {text: step.toolName}),
            element("span", {text: chatToolStatusText(step.status, step.durationMillis)})
        );
        const payloads = element("div", {className: "chat-tool-payloads"});
        payloads.append(
            renderToolCallPayload("调用入参（已脱敏）", step.input, "未记录调用入参。"),
            renderToolCallPayload("返回值（已脱敏）", step.output, "未记录返回值或错误信息。")
        );
        section.dataset.status = String(step.status || "UNKNOWN");
        section.append(heading, payloads);
        return section;
    }

    function chatToolStatusText(status, durationMillis = null) {
        const labels = {
            RUNNING: "执行中",
            WAITING_APPROVAL: "等待审批",
            CANCELLING: "停止中",
            CANCELLED: "已停止",
            SUCCEEDED: "执行成功",
            FAILED: "执行失败",
            DENIED: "已拒绝"
        };
        const label = labels[status] || "已完成";
        return durationMillis === null || durationMillis === undefined ? label : `${label} · ${durationMillis} ms`;
    }

    function appendChatStreamingMessage() {
        const container = $("chatMessageList");
        const article = element("article", {className: "chat-message chat-message-agent is-streaming"});
        article.append(element("p", {className: "chat-message-label", text: "Agent · 正在生成"}));
        const bubble = element("div", {className: "chat-message-bubble"});
        const trace = element("details", {className: "chat-execution-trace is-live"});
        trace.open = true;
        trace.hidden = true;
        const traceSummary = element("summary", {text: "执行过程 · 正在运行"});
        const traceBody = element("div", {className: "chat-execution-body"});
        trace.append(traceSummary, traceBody);
        const output = element("div", {className: "markdown-output"});
        output.id = "chatStreamOutput";
        bubble.append(trace, output);
        article.append(bubble);
        container.append(article);
        return {article, output, trace, traceSummary, traceBody, steps: new Map()};
    }

    function renderChatProgress(streamMessage, progress) {
        if (!streamMessage || !progress?.type) return;
        streamMessage.trace.hidden = false;
        const isThinking = progress.type.startsWith("THINKING_");
        const key = isThinking
            ? `thinking:${progress.blockId || progress.replyId || "current"}`
            : `tool:${progress.toolCallId || progress.toolName || "current"}`;
        let step = streamMessage.steps.get(key);
        if (!step) {
            const section = element("section", {
                className: `chat-execution-step chat-execution-${isThinking ? "thinking" : "tool"}`
            });
            const heading = element("div", {className: "chat-execution-step-heading"});
            const title = element("strong", {text: isThinking ? "思考过程" : (progress.toolName || "Tool")});
            const status = element("span", {text: isThinking ? "正在思考" : "准备调用"});
            heading.append(title, status);
            const content = element("div", {
                className: isThinking ? "chat-thinking-content markdown-output" : "chat-tool-live-content",
                text: isThinking ? "模型正在生成思考内容…" : "等待工具参数准备完成。"
            });
            section.append(heading, content);
            step = {section, title, status, content, isThinking, input: "", output: "", durationMillis: null};
            streamMessage.steps.set(key, step);
            streamMessage.traceBody.append(section);
        }
        if (!isThinking && progress.toolName) step.title.textContent = progress.toolName;
        if (progress.type === "THINKING_STARTED") {
            step.status.textContent = "正在思考";
        } else if (progress.type === "THINKING_COMPLETED") {
            step.status.textContent = "模型提供 · 已完成";
            renderMarkdown(step.content, String(progress.content || ""));
        } else if (progress.type === "TOOL_CALL_STARTED") {
            step.status.textContent = "参数已准备";
            step.input = String(progress.input || "");
            renderChatLiveToolPayload(step);
        } else if (progress.type === "TOOL_CALL_COMPLETED") {
            step.status.textContent = "参数已准备";
            if (!step.input) step.content.textContent = "正在整理工具调用入参。";
        } else if (progress.type === "TOOL_EXECUTION_STARTED") {
            step.status.textContent = "执行中";
            if (!step.input) step.content.textContent = "已进入受治理工具执行阶段。";
            step.section.dataset.status = "RUNNING";
        } else if (progress.type === "TOOL_EXECUTION_COMPLETED") {
            step.output = String(progress.output || "");
            step.durationMillis = progress.durationMillis ?? null;
            step.status.textContent = chatToolStatusText(progress.status, step.durationMillis);
            renderChatLiveToolPayload(step);
            step.section.dataset.status = String(progress.status || "UNKNOWN");
        }
        streamMessage.traceSummary.textContent = `执行过程 · ${streamMessage.steps.size} 个步骤 · 正在运行`;
        scrollChatToBottom();
    }

    function renderChatLiveToolPayload(step) {
        const payloads = element("div", {className: "chat-tool-payloads"});
        payloads.append(
            renderToolCallPayload("调用入参（已脱敏）", step.input, "尚未收到调用入参。"),
            renderToolCallPayload("返回值（已脱敏）", step.output, "等待工具返回。")
        );
        step.content.replaceChildren(payloads);
    }

    function scrollChatToBottom(force = false) {
        if (chatUx.scroll(force)) return;
        const container = $("chatMessageList");
        if (container) container.scrollTop = container.scrollHeight;
    }

    function setChatBusy(busy) {
        state.chatBusy = busy;
        [!unifiedChat() && $("chatAgentSelect"), $("newChatConversationBtn"), $("newChatConversationTopBtn"),
            !unifiedChat() && $("chatLocalClientDevice"), !unifiedChat() && $("chatLocalClientMode"), $("chatSendBtn")].filter(Boolean)
            .forEach((control) => { control.disabled = busy; });
        document.querySelectorAll(".chat-local-client-categories input")
            .forEach((control) => { control.disabled = (!unifiedChat() && busy) || !$("chatLocalClientDevice")?.value; });
        if (chatUsesWorkspace()) renderWorkspaceChoice();
        else updateChatSendAvailability();
    }

    function updateChatSendAvailability() {
        const waiting = [...state.pendingApprovals.values()]
            .some((approval) => approval.status === "PENDING");
        const sendButton = $("chatSendBtn");
        const input = $("chatInput");
        const resuming = [...state.approvalSubmissions].some((id) => state.pendingApprovals.has(id)
            || state.approvalHistory.some((approval) => approval.approvalId === id));
        const active = Boolean(state.activeChatRun);
        const unknown = chatUx.isUnknown();
        const workspaceBlocked = chatUsesWorkspace() && !workspaceChoice.ready();
        const criteria = state.chatBusy || state.chatLoading || active || waiting || resuming || unknown || workspaceBlocked
            || (unifiedChat() && state.chatProject?.state === "ARCHIVED");
        if (sendButton) sendButton.disabled = criteria || (unifiedChat() && !$("chatAgentSelect")?.value);
        if (input) input.disabled = criteria;
        const workspaceNew = $("chatWorkspaceNew");
        // loadChatMessages 或运行终态收口后会刷新此处，同步解除“新会话换目录”在加载期间的禁用态。
        if (workspaceNew) {
            workspaceNew.disabled = state.chatBusy || state.chatLoading || active;
        }
        const stop = $("chatStopBtn");
        if (stop) {
            stop.hidden = !active;
            stop.disabled = state.chatCancelPending || state.activeChatRun?.status === "CANCELLING" || state.chatLoading;
        }
        const liveStatus = $("chatLiveStatus");
        if (liveStatus) {
            const activePhase = [...state.pendingApprovals.values(), ...state.approvalHistory]
                .filter((approval) => state.approvalSubmissions.has(approval.approvalId))
                .map((approval) => state.approvalFeedback.get(approval.approvalId)?.phase);
            liveStatus.textContent = state.activeChatRun?.status === "CANCELLING" ? "正在停止，等待执行收口"
                : state.chatCancelPending ? "正在提交停止" : state.chatBusy ? "正在生成" : activePhase.includes("RESUMING") ? "正在恢复运行"
                : activePhase.includes("CHECKING") ? "正在核对审批状态" : resuming ? "正在提交审批"
                    : state.chatLoading ? "正在确认会话状态" : unknown ? "发送结果未确认，请核对本轮状态" : waiting ? "请先处理待审批操作"
                        : active ? "本轮仍在运行" : "已就绪";
            if (unifiedChat() && state.activeChatRun?.agentId) {
                const actor = state.agents.find(item => item.id === state.activeChatRun.agentId);
                liveStatus.textContent += ` · ${actor?.name || shortIdentifier(state.activeChatRun.agentId)}`;
            }
            if (unifiedChat()) liveStatus.title = liveStatus.textContent;
            liveStatus.classList.toggle("is-streaming", state.chatBusy);
            if (chatUx.enabled()) liveStatus.dataset.phase = unknown ? "unknown"
                : state.activeChatRun?.status === "CANCELLING" ? "stopping"
                    : waiting ? "approval" : state.chatLoading ? "loading" : active || state.chatBusy || resuming ? "running" : "ready";
        }
    }

    async function sendChatMessage() {
        if (chatUx.isUnknown() || state.chatBusy || state.chatLoading || state.activeChatRun || [...state.pendingApprovals.values()]
                .some((approval) => approval.status === "PENDING" || state.approvalSubmissions.has(approval.approvalId))
                || state.approvalHistory.some((approval) => state.approvalSubmissions.has(approval.approvalId))) return;
        if (chatUsesWorkspace() && !workspaceChoice.ready()) {
            setStatus($("chatFormStatus"), "工作区目录状态尚未确认，请重新读取后发送。", "error");
            return;
        }
        const agentId = $("chatAgentSelect")?.value;
        const input = $("chatInput")?.value.trim();
        if (!agentId || !input) {
            setStatus($("chatFormStatus"), "请选择 Agent 并输入消息。", "error");
            return;
        }
        const project = unifiedChat() ? state.chatProject : null;
        let body;
        try {
            const localClient = selectedLocalClient();
            body = unifiedChat() ? window.CmAgentV3ConversationNavigation.requestPayload(
                input, localClient, project, $("v3UnifiedProjectMode")?.value, state.referencedProjectPaths)
                : {input, localClient};
        } catch (error) {
            setStatus($("chatFormStatus"), error.message, "error");
            return;
        }
        const streamText = typeof createStreamTextAccumulator === "function"
            ? createStreamTextAccumulator()
            : {
                text: "",
                append(payload) {
                    const chunk = typeof payload === "string" ? payload : String(payload?.delta || "");
                    this.text += chunk;
                    return chunk ? this.text : "";
                }
            };
        let streamRenderer = null;
        const operationSession = sessionEpoch.capture();
        let operationConversationId = null;
        const operationCurrent = () => sessionEpoch.isCurrent(operationSession)
            && (unifiedChat() || state.selectedAgentId === agentId)
            && (!operationConversationId || state.selectedConversationId === operationConversationId);
        try {
            setChatBusy(true);
            await withSubmitState($("chatSendBtn"), async () => {
                state.selectedAgentId = agentId;
                const conversationId = await ensureConversation(agentId);
                if (!conversationId) return;
                operationConversationId = conversationId;
                if (!operationCurrent()) return;
                if (chatUsesWorkspace()) {
                    await workspaceChoice.load(chatWorkspaceAgent(), conversationId);
                    if (!operationCurrent()) return;
                    if (!workspaceChoice.ready()) throw new Error("工作区目录状态不可用，请重新读取或新建会话。");
                }
                chatUx.beginSubmission($("chatInput").value);
                const session = sessionEpoch.capture();
                const isCurrent = () => sessionEpoch.isCurrent(session) && sameChat(agentId, conversationId);
                const container = $("chatMessageList");
                container.querySelector(".chat-welcome")?.remove();
                container.append(createChatMessage({role: "USER", contentBlocks: [{type: "TEXT", text: input}]}));
                const streamMessage = appendChatStreamingMessage();
                streamRenderer = typeof createStreamingMarkdownRenderer === "function"
                    ? createStreamingMarkdownRenderer(streamMessage.output, () => {
                        if (isCurrent()) scrollChatToBottom();
                    })
                    : {
                        update(source) { renderMarkdown(streamMessage.output, source, {streaming: true}); scrollChatToBottom(); },
                        flush() {},
                        cancel() {}
                    };
                scrollChatToBottom(true);
                if (!chatUx.enabled()) $("chatInput").value = "";
                setStatus($("chatFormStatus"), "正在接收回答…", "neutral");
                let result = null;
                let approvalRequired = null;
                await api.stream(`/api/agents/${encodeURIComponent(agentId)}/conversations/${encodeURIComponent(conversationId)}/messages/stream`, chatOptions({
                    method: "POST",
                    body: JSON.stringify(body)
                }, project), (event) => {
                    if (!isCurrent()) return;
                    if (event.type === "started") {
                        chatUx.acceptSubmission();
                        if (typeof clearReferencedProjectPaths === "function") clearReferencedProjectPaths();
                        setActiveChatRun({id: event.data?.runId, agentId, status: "RUNNING"});
                    } else if (event.type === "delta") {
                        const updated = streamText.append(event.data);
                        if (!updated) return;
                        streamRenderer.update(updated);
                    } else if (event.type === "progress") {
                        renderChatProgress(streamMessage, event.data);
                    } else if (event.type === "completed") {
                        streamRenderer.flush();
                        chatUx.acceptSubmission();
                        if (typeof clearReferencedProjectPaths === "function") clearReferencedProjectPaths();
                        result = event.data;
                    } else if (event.type === "approval-required") {
                        streamRenderer.flush();
                        chatUx.acceptSubmission();
                        if (typeof clearReferencedProjectPaths === "function") clearReferencedProjectPaths();
                        approvalRequired = event.data;
                    } else if (event.type === "error") {
                        streamRenderer.flush();
                        throw streamEventError(event.data, "会话运行失败");
                    }
                });
                if (!isCurrent()) return;
                if (!result && !approvalRequired) throw new Error("运行未返回最终结果，请刷新会话确认状态。");
                await refreshChatNavigation(agentId);
                if (!isCurrent()) return;
                await loadChatMessages(agentId, conversationId);
                if (!isCurrent()) return;
                if (approvalRequired) setStatus($("chatFormStatus"), "运行已暂停，请处理下方高风险工具审批。", "neutral");
                else showChatRunOutcome(result?.run);
            });
        } catch (error) {
            streamRenderer?.cancel();
            if (!operationCurrent()) return;
            chatUx.failSubmission(error);
            setStatus($("chatFormStatus"), chatUx.isUnknown()
                ? `${error.message} 请核对本轮状态；未确认前不会再次发送。` : error.message, "error");
            if (state.selectedConversationId) {
                loadChatMessages(agentId, state.selectedConversationId).catch(() => {});
            }
        } finally {
            streamRenderer?.cancel();
            if (operationCurrent()) setChatBusy(false);
        }
    }

    // 轮询只查询权威状态，不关闭 SSE，也不重放消息、停止或审批写入；旧会话和旧登录的响应不得改动新页面。
    function setActiveChatRun(run) {
        window.clearTimeout(chatRunTimer);
        state.activeChatRun = run?.id && ["RUNNING", "WAITING_APPROVAL", "CANCELLING"].includes(run.status) ? run : null;
        updateChatSendAvailability();
        if (typeof renderWorkspaceChoice === "function") renderWorkspaceChoice();
        if (!state.activeChatRun || run.status === "WAITING_APPROVAL") return;
        const session = sessionEpoch.capture();
        const agentId = state.selectedAgentId;
        const conversationId = state.selectedConversationId;
        const runId = run.id;
        chatRunTimer = window.setTimeout(async () => {
            const isCurrent = () => sessionEpoch.isCurrent(session) && sameChat(agentId, conversationId)
                && state.activeChatRun?.id === runId;
            if (!isCurrent()) return;
            try {
                const row = await api.request(`${chatBase(agentId, conversationId)}/runs/${encodeURIComponent(runId)}`, chatOptions());
                if (!isCurrent()) return;
                if (["RUNNING", "WAITING_APPROVAL", "CANCELLING"].includes(row.status)) {
                    setActiveChatRun(row);
                } else {
                    // 终态持久化与消息收口在同一短事务，刷新后才开放发送。
                    const loaded = await loadChatMessages(agentId, conversationId);
                    if (loaded && sessionEpoch.isCurrent(session) && sameChat(agentId, conversationId) && !state.activeChatRun) {
                        showChatRunOutcome(row);
                    }
                }
            } catch (error) {
                if (isCurrent()) {
                    state.chatLoading = true;
                    updateChatSendAvailability();
                    setStatus($("chatFormStatus"), `${error.message} 请重新核对本轮状态。`, "error");
                }
            }
        }, 1200);
    }

    async function stopChatRun() {
        const run = state.activeChatRun;
        if (!run || state.chatCancelPending || run.status === "CANCELLING") return;
        const agentId = state.selectedAgentId;
        const conversationId = state.selectedConversationId;
        const session = sessionEpoch.capture();
        const isCurrent = () => sessionEpoch.isCurrent(session) && sameChat(agentId, conversationId) && state.activeChatRun?.id === run.id;
        state.chatCancelPending = true;
        updateChatSendAvailability();
        try {
            const row = await api.request(`${chatBase(agentId, conversationId)}/runs/${encodeURIComponent(run.id)}/cancel`, chatOptions({method: "POST"}));
            if (!isCurrent()) return;
            setActiveChatRun(row);
            setStatus($("chatFormStatus"), row.status === "CANCELLING" ? "已登记停止，正在等待当前执行退出。"
                : row.status === "CANCELLED" ? "本轮已停止，已保留输出内容。" : "本轮已结束，正在核对最终结果。", "neutral");
            if (!state.activeChatRun) await loadChatMessages(agentId, conversationId);
        } catch (error) {
            if (isCurrent()) {
                state.chatLoading = true;
                setStatus($("chatFormStatus"), `${error.message} 请核对本轮状态；系统不会自动重试停止。`, "error");
            }
        } finally {
            if (sessionEpoch.isCurrent(session) && state.selectedConversationId === conversationId) {
                state.chatCancelPending = false;
                updateChatSendAvailability();
            }
        }
    }

    let streamingMarkdownOutput = "";

    function renderStreamingRunDetail(input) {
        const container = $("runDetail");
        if (!container) return;
        streamingMarkdownOutput = "";
        container.classList.add("is-streaming");
        const heading = element("div", {className: "panel-heading run-streaming-heading"});
        const titleGroup = element("div");
        titleGroup.append(
            element("p", {className: "eyebrow", text: "流式运行"}),
            element("h2", {text: "正在生成回答"})
        );
        heading.append(titleGroup, statusBadge("RUNNING"));
        const inputSection = element("section", {className: "detail-section run-input-section"});
        inputSection.append(element("h3", {text: "本次输入"}), element("p", {className: "run-copy-block", text: input}));
        const outputSection = element("section", {className: "detail-section stream-output-section"});
        const outputHeading = element("div", {className: "stream-output-heading"});
        outputHeading.append(element("h3", {text: "实时输出"}), element("span", {className: "stream-output-state", text: "正在接收 · Markdown"}));
        const output = element("div", {className: "markdown-output"});
        output.id = "streamOutput";
        output.setAttribute("aria-live", "polite");
        outputSection.append(outputHeading, output);
        container.replaceChildren(heading, inputSection, outputSection);
    }

    function appendStreamingOutput(delta) {
        const output = $("streamOutput");
        if (!output) return;
        streamingMarkdownOutput += delta;
        renderMarkdown(output, streamingMarkdownOutput, {streaming: true});
        output.scrollTop = output.scrollHeight;
    }

    function setStreamingOutput(value) {
        const output = $("streamOutput");
        if (!output) return;
        streamingMarkdownOutput = value;
        renderMarkdown(output, streamingMarkdownOutput, {streaming: false});
        output.scrollTop = output.scrollHeight;
    }

    /**
     * 按 replyId / blockId 累加流式文本分片。
     *
     * <p>多轮工具调用或分段输出会切换 {@code replyId}/{@code blockId}；若前一块结尾未带双换行，
     * 直接拼接会把后一块的代码围栏、标题或列表粘在前文末尾导致 Markdown 无法识别，因此切块时补足段落换行。</p>
     */
    function createStreamTextAccumulator() {
        let text = "";
        let lastBlockKey = "";
        return {
            append(payload) {
                const delta = typeof payload === "string" ? payload : String(payload?.delta || "");
                if (!delta) return "";
                const replyId = typeof payload === "object" && payload?.replyId ? String(payload.replyId) : "";
                const blockId = typeof payload === "object" && payload?.blockId ? String(payload.blockId) : "";
                const blockKey = replyId || blockId ? `${replyId}\u0000${blockId}` : "";
                if (blockKey && lastBlockKey && blockKey !== lastBlockKey && text) {
                    if (!text.endsWith("\n\n")) {
                        text += text.endsWith("\n") ? "\n" : "\n\n";
                    }
                }
                if (blockKey) lastBlockKey = blockKey;
                text += delta;
                return text;
            },
            value() {
                return text;
            }
        };
    }

    /**
     * 将高频流式 Markdown 重绘合并到单帧渲染，减少闪烁并允许在终态前强制刷新。
     *
     * <p>浏览器环境下使用 {@code requestAnimationFrame} 合帧；无帧回调的测试环境退化为同步渲染。</p>
     */
    function createStreamingMarkdownRenderer(container, onRendered = () => {}) {
        let pendingSource = null;
        let frameId = null;
        const schedule = typeof window !== "undefined" && typeof window.requestAnimationFrame === "function"
            ? window.requestAnimationFrame.bind(window) : null;
        const cancelFrame = typeof window !== "undefined" && typeof window.cancelAnimationFrame === "function"
            ? window.cancelAnimationFrame.bind(window) : null;

        function paint() {
            frameId = null;
            if (pendingSource === null || !container) return;
            const source = pendingSource;
            pendingSource = null;
            renderMarkdown(container, source, {streaming: true});
            onRendered();
        }

        return {
            update(source) {
                pendingSource = String(source || "");
                if (!schedule) {
                    paint();
                    return;
                }
                if (frameId === null) frameId = schedule(paint);
            },
            flush() {
                if (frameId !== null && cancelFrame) cancelFrame(frameId);
                paint();
            },
            cancel() {
                if (frameId !== null && cancelFrame) cancelFrame(frameId);
                frameId = null;
                pendingSource = null;
            }
        };
    }

    /**
     * 将模型输出以受限 Markdown 转换为 DOM 节点。
     *
     * <p>模型文本始终通过 {@code textContent} 或文本节点写入，绝不将模型输出交给
     * {@code innerHTML} 解析；链接协议也会白名单校验，以避免运行结果突破控制台安全边界。
     * 在流式增量场景（{@code options.streaming === true}）下，会临时补全未闭合的行内格式与半截代码块/表格，
     * 并在重绘前后保留代码块与表格的横向滚动位置。</p>
     *
     * @param container 接收渲染结果的容器
     * @param source 模型返回的 Markdown 原文
     * @param options 渲染选项，支持 {@code {streaming: boolean}}
     */
    function renderMarkdown(container, source, options = {}) {
        const streaming = Boolean(options?.streaming);
        const scrollLefts = typeof container.querySelectorAll === "function"
            ? [...container.querySelectorAll(".markdown-code-block, .markdown-table-scroll")].map((node) => node.scrollLeft || 0)
            : [];
        container.replaceChildren(markdownFragment(String(source || ""), {streaming}));
        if (scrollLefts.length && typeof container.querySelectorAll === "function") {
            const nextScrollables = container.querySelectorAll(".markdown-code-block, .markdown-table-scroll");
            for (let i = 0; i < Math.min(scrollLefts.length, nextScrollables.length); i += 1) {
                if (scrollLefts[i] > 0) nextScrollables[i].scrollLeft = scrollLefts[i];
            }
        }
    }

    function matchCodeFenceStart(line) {
        const match = line.match(/^\s*(`{3,}|~{3,})([^\n]*)$/);
        if (!match) return null;
        const marker = match[1];
        const info = match[2] || "";
        // CommonMark 约束：反引号代码围栏的信息串中不能再包含反引号，避免把单行 ```code``` 误判为多行代码块。
        if (marker[0] === "`" && info.includes("`")) return null;
        return {char: marker[0], length: marker.length, info};
    }

    function isCodeFenceClose(line, fence) {
        const trimmed = line.trim();
        if (trimmed.length < fence.length) return false;
        for (let i = 0; i < trimmed.length; i += 1) {
            if (trimmed[i] !== fence.char) return false;
        }
        return true;
    }

    function isPartialCodeFenceClose(line, fence) {
        const trimmed = line.trim();
        if (!trimmed || trimmed.length >= fence.length) return false;
        for (let i = 0; i < trimmed.length; i += 1) {
            if (trimmed[i] !== fence.char) return false;
        }
        return true;
    }

    function isStreamingPartialBlockLine(line) {
        return /^\s*(?:`{1,2}|~{1,2})$/.test(line)
            || /^#{1,6}\s*$/.test(line)
            || /^\s*[-*_]{2}\s*$/.test(line)
            || /^\s*(?:[-+*]|\d+[.)])\s*$/.test(line);
    }

    function markdownFragment(source, {streaming = false} = {}) {
        const fragment = document.createDocumentFragment();
        const lines = source.replace(/\r\n?/g, "\n").split("\n");
        const lastIndex = lines.length - 1;
        let index = 0;
        while (index < lines.length) {
            const line = lines[index];
            if (!line.trim()) {
                index += 1;
                continue;
            }
            if (streaming && index === lastIndex && isStreamingPartialBlockLine(line)) {
                index += 1;
                continue;
            }
            const fence = matchCodeFenceStart(line);
            if (fence) {
                const codeLines = [];
                index += 1;
                let closed = false;
                while (index < lines.length) {
                    if (isCodeFenceClose(lines[index], fence)) {
                        closed = true;
                        index += 1;
                        break;
                    }
                    codeLines.push(lines[index]);
                    index += 1;
                }
                // 流式接收闭合围栏时（先收到 ` 或 ``），隐藏末尾半截围栏字符避免在代码块底部闪烁。
                if (streaming && !closed && codeLines.length && isPartialCodeFenceClose(codeLines[codeLines.length - 1], fence)) {
                    codeLines.pop();
                }
                const pre = element("pre", {className: "markdown-code-block"});
                const code = element("code", {text: codeLines.join("\n")});
                const language = fence.info.trim().split(/\s+/)[0]?.toLowerCase() || "";
                if (/^[a-z0-9+#.-]{1,32}$/.test(language)) {
                    code.className = `language-${language}`;
                    pre.dataset.language = language;
                }
                if (streaming && !closed) pre.dataset.streaming = "true";
                pre.append(code);
                fragment.append(pre);
                continue;
            }
            const heading = line.match(/^(#{1,6})\s+(.+)$/);
            if (heading) {
                const node = element(`h${heading[1].length}`);
                appendInlineMarkdown(node, heading[2], streaming && index === lastIndex);
                fragment.append(node);
                index += 1;
                continue;
            }
            if (/^\s{0,3}([-*_])(?:\s*\1){2,}\s*$/.test(line)) {
                fragment.append(element("hr"));
                index += 1;
                continue;
            }
            if (isMarkdownTable(lines, index, streaming)) {
                const headers = markdownTableCells(lines[index]);
                const wrapper = element("div", {className: "markdown-table-scroll"});
                const table = element("table");
                const head = element("thead");
                const row = element("tr");
                headers.forEach((value) => {
                    const cell = element("th");
                    appendInlineMarkdown(cell, value, false);
                    row.append(cell);
                });
                head.append(row);
                table.append(head);
                const body = element("tbody");
                index += 2;
                while (index < lines.length && lines[index].includes("|") && lines[index].trim()) {
                    const isTrailingRow = streaming && index === lastIndex;
                    if (isTrailingRow && /^\s*\|+\s*$/.test(lines[index])) {
                        index += 1;
                        break;
                    }
                    const cells = markdownTableCells(lines[index]);
                    const bodyRow = element("tr");
                    headers.forEach((ignored, cellIndex) => {
                        const cell = element("td");
                        const isTrailingCell = isTrailingRow && cellIndex === Math.min(cells.length, headers.length) - 1;
                        appendInlineMarkdown(cell, cells[cellIndex] || "", isTrailingCell);
                        bodyRow.append(cell);
                    });
                    body.append(bodyRow);
                    index += 1;
                }
                table.append(body);
                wrapper.append(table);
                fragment.append(wrapper);
                continue;
            }
            const unordered = line.match(/^\s*[-+*]\s+(.+)$/);
            const ordered = line.match(/^\s*\d+[.)]\s+(.+)$/);
            if (unordered || ordered) {
                const list = element(unordered ? "ul" : "ol");
                const matcher = unordered ? /^\s*[-+*]\s+(.+)$/ : /^\s*\d+[.)]\s+(.+)$/;
                while (index < lines.length) {
                    const item = lines[index].match(matcher);
                    if (!item) break;
                    const listItem = element("li");
                    appendInlineMarkdown(listItem, item[1], streaming && index === lastIndex);
                    list.append(listItem);
                    index += 1;
                }
                fragment.append(list);
                continue;
            }
            if (/^>\s?/.test(line)) {
                const quoteLines = [];
                const quoteStart = index;
                while (index < lines.length && /^>\s?/.test(lines[index])) {
                    quoteLines.push(lines[index].replace(/^>\s?/, ""));
                    index += 1;
                }
                const quote = element("blockquote");
                quote.append(markdownFragment(quoteLines.join("\n"), {
                    streaming: streaming && quoteStart + quoteLines.length - 1 === lastIndex
                }));
                fragment.append(quote);
                continue;
            }
            const paragraphLines = [];
            const paragraphStart = index;
            while (index < lines.length && lines[index].trim() && !isMarkdownBlockStart(lines, index, streaming)) {
                paragraphLines.push(lines[index]);
                index += 1;
            }
            if (!paragraphLines.length) {
                paragraphLines.push(lines[index]);
                index += 1;
            }
            const paragraph = element("p");
            appendMarkdownParagraph(paragraph, paragraphLines, streaming && paragraphStart + paragraphLines.length - 1 === lastIndex);
            fragment.append(paragraph);
        }
        return fragment;
    }

    function isMarkdownBlockStart(lines, index, streaming = false) {
        const line = lines[index] || "";
        return Boolean(matchCodeFenceStart(line))
                || /^(#{1,6})\s+/.test(line)
                || /^\s{0,3}([-*_])(?:\s*\1){2,}\s*$/.test(line)
                || /^\s*[-+*]\s+/.test(line)
                || /^\s*\d+[.)]\s+/.test(line)
                || /^>\s?/.test(line)
                || isMarkdownTable(lines, index, streaming)
                || (streaming && index === lines.length - 1 && isStreamingPartialBlockLine(line));
    }

    function isMarkdownTable(lines, index, streaming = false) {
        if (!lines[index]?.includes("|") || !lines[index + 1]) return false;
        const nextLine = lines[index + 1];
        if (streaming && index + 1 === lines.length - 1 && /^\s*\|?[\s:|-]*-[\s:|-]*$/.test(nextLine)) {
            return true;
        }
        const separators = markdownTableCells(nextLine);
        return separators.length > 0 && separators.every((value) => /^:?-{1,}:?$/.test(value));
    }

    function markdownTableCells(line) {
        return line.trim().replace(/^\||\|$/g, "").split("|").map((value) => value.trim());
    }

    function appendMarkdownParagraph(container, lines, streamingTail = false) {
        lines.forEach((line, index) => {
            const hardBreak = / {2}$/.test(line);
            const isLast = streamingTail && index === lines.length - 1;
            appendInlineMarkdown(container, hardBreak ? line.slice(0, -2) : line, isLast);
            if (index < lines.length - 1) container.append(hardBreak ? element("br") : document.createTextNode(" "));
        });
    }

    /**
     * 为流式末尾活跃行临时补全尚未闭合的行内 Markdown 语法，避免原始星号、反引号或半截链接地址闪现。
     *
     * <p>本函数仅用于流式预览，不改写服务端持久化原文；采用单趟线性扫描，避免复杂正则回溯。</p>
     */
    function completeStreamingInline(source) {
        let text = String(source || "");
        if (!text) return "";
        // 扫描行内代码与强调标记状态；代码反引号内的字符按纯文本处理，不参与强调匹配。
        let inCodeTicks = 0;
        let codeStart = -1;
        const markers = [];
        for (let i = 0; i < text.length; ) {
            if (text[i] === "`") {
                let end = i;
                while (end < text.length && text[end] === "`") end += 1;
                const run = end - i;
                if (inCodeTicks === 0) {
                    inCodeTicks = run;
                    codeStart = i;
                } else if (run === inCodeTicks) {
                    inCodeTicks = 0;
                    codeStart = -1;
                }
                i = end;
                continue;
            }
            if (inCodeTicks > 0) {
                i += 1;
                continue;
            }
            const pair = text.slice(i, i + 2);
            if (pair === "**" || pair === "~~" || (pair === "__" && !/[A-Za-z0-9_]/.test(text[i - 1] || ""))) {
                if (markers.at(-1)?.token === pair) markers.pop();
                else markers.push({token: pair, index: i});
                i += 2;
                continue;
            }
            if (text[i] === "*" && text[i + 1] !== "*") {
                const top = markers.at(-1);
                if (top?.token === "*") {
                    markers.pop();
                } else if (top?.token === "**" && i === text.length - 1) {
                    // **加粗* 场景：末尾单个 * 通常是闭合 ** 的前半部分，留给下方统一剥离并补齐 **。
                    i += 1;
                    continue;
                } else if (text[i + 1] && !/\s/.test(text[i + 1])) {
                    markers.push({token: "*", index: i});
                }
                i += 1;
                continue;
            }
            i += 1;
        }
        if (inCodeTicks > 0) {
            const inner = text.slice(codeStart + inCodeTicks);
            if (!inner) return text.slice(0, codeStart);
            return `${text}${"`".repeat(inCodeTicks)}`;
        }
        // 隐藏流式阶段尚未闭合的链接地址部分（[标题](https://... -> 标题），待右括号到达后立即渲染为链接。
        const openLink = text.match(/\[([^\]\n]+)\]\([^)\n]*$/);
        if (openLink) {
            text = `${text.slice(0, openLink.index)}${openLink[1]}`;
        }
        for (let m = markers.length - 1; m >= 0; m -= 1) {
            const {token, index} = markers[m];
            const after = text.slice(index + token.length);
            if (!after) {
                text = text.slice(0, index);
                continue;
            }
            if (token.length === 2 && after.endsWith(token[0]) && !after.endsWith(token)) {
                const body = after.slice(0, -1);
                text = body ? `${text.slice(0, index)}${token}${body}${token}` : text.slice(0, index);
            } else {
                text += token;
            }
        }
        return text;
    }

    function appendInlineMarkdown(container, source, streaming = false) {
        const text = streaming ? completeStreamingInline(source) : String(source || "");
        const tokenPattern = /(`+)(?!`)([^`\n]+(?:`(?!`)[^`\n]*)*?)\1|\[[^\]]+\]\([^)]+\)|\*\*[^*\n]+\*\*|(?<![A-Za-z0-9_])__[^_\n]+__(?![A-Za-z0-9_])|~~[^~\n]+~~|\*[^*\n]+\*|(?<![A-Za-z0-9_])_[^_\n]+_(?![A-Za-z0-9_])/g;
        let cursor = 0;
        for (const match of text.matchAll(tokenPattern)) {
            if (match.index > cursor) container.append(document.createTextNode(text.slice(cursor, match.index)));
            appendMarkdownToken(container, match[0], match[1], match[2]);
            cursor = match.index + match[0].length;
        }
        if (cursor < text.length) container.append(document.createTextNode(text.slice(cursor)));
    }

    function appendMarkdownToken(container, token, codeTicks, codeBody) {
        if (codeTicks) {
            const cleaned = codeBody.length >= 2 && codeBody.startsWith(" ") && codeBody.endsWith(" ") && codeBody.trim()
                ? codeBody.slice(1, -1) : codeBody;
            container.append(element("code", {text: cleaned}));
            return;
        }
        const link = token.match(/^\[([^\]]+)]\(([^)]+)\)$/);
        if (link) {
            const href = safeMarkdownLink(link[2]);
            if (!href) {
                container.append(document.createTextNode(token));
                return;
            }
            const anchor = element("a");
            anchor.href = href;
            if (!href.startsWith("#")) {
                anchor.target = "_blank";
                anchor.rel = "noreferrer noopener";
            }
            appendInlineMarkdown(anchor, link[1], false);
            container.append(anchor);
            return;
        }
        const marker = token.startsWith("**") || token.startsWith("__") ? 2 : token.startsWith("~~") ? 2 : 1;
        const tagName = token.startsWith("**") || token.startsWith("__") ? "strong"
                : token.startsWith("~~") ? "del" : "em";
        const node = element(tagName);
        appendInlineMarkdown(node, token.slice(marker, -marker), false);
        container.append(node);
    }

    function safeMarkdownLink(value) {
        const raw = String(value || "").trim();
        if (raw.startsWith("#")) return raw;
        try {
            const url = new URL(raw, window.location.origin);
            return ["http:", "https:", "mailto:"].includes(url.protocol) ? url.href : "";
        } catch {
            return "";
        }
    }

    async function loadRuns({append = false} = {}) {
        const agentId = $("runAgentSelect")?.value || state.selectedAgentId;
        if (!agentId) {
            state.runs = [];
            state.runCursor = "";
            renderRuns();
            updateOverview();
            return;
        }
        if (!append) {
            state.selectedAgentId = agentId;
            state.selectedRunId = "";
            if ($("runDetail")) renderMessage($("runDetail"), "选择一条运行记录查看详情。");
        }
        const basePath = `/api/agents/${encodeURIComponent(agentId)}/runs`;
        const runFilterStatus = $("runFilterStatus")?.value || "";
        const runFilterQuery = $("runFilterQuery")?.value?.trim() || "";
        const path = typeof core.buildRunQueryPath === "function"
            ? core.buildRunQueryPath(agentId, {
                limit: 20,
                cursor: append ? state.runCursor : "",
                status: runFilterStatus,
                query: runFilterQuery
            })
            : core.buildCursorPath(basePath, 20, append ? state.runCursor : "");
        const page = await api.request(path);
        state.runsLoadError = "";
        const merged = core.appendCursorPage(append ? state.runs : [], page);
        state.runs = merged.items;
        state.runCursor = merged.nextCursor;
        renderRuns();
        updateOverview();
    }

    function renderRuns() {
        const container = $("runList");
        if (!container) return;
        container.replaceChildren();
        if (!state.runs.length) {
            container.append(emptyState(state.selectedAgentId ? "当前 Agent 暂无运行记录。" : "请选择 Agent。"));
        } else {
            state.runs.forEach((run) => {
                const item = element("button", {className: "resource-item", type: "button"});
                item.classList.toggle("active", run.id === state.selectedRunId);
                const heading = element("span", {className: "resource-heading"});
                heading.append(statusBadge(run.status));
                heading.append(element("strong", {text: core.formatDateTime(run.startedAt)}));
                item.append(heading);
                item.append(element("span", {text: compactText(run.input, 90) || "无输入"}));
                const metricParts = [];
                if (run.durationMillis !== null && run.durationMillis !== undefined && typeof core.formatDuration === "function") {
                    metricParts.push(`耗时 ${core.formatDuration(run.durationMillis)}`);
                }
                if (Number.isInteger(run.totalTokens)) {
                    metricParts.push(`${run.totalTokens.toLocaleString("zh-CN")} Tokens`);
                }
                if (metricParts.length) {
                    item.append(element("span", {className: "v3-run-item-metrics", text: metricParts.join(" · ")}));
                }
                item.addEventListener("click", () => loadRunDetail(run.id));
                container.append(item);
            });
        }
        $("loadMoreRunsBtn").hidden = !state.runCursor;
        $("runsEndStatus").textContent = state.runs.length && !state.runCursor ? "已加载全部" : "";
    }

    async function loadRunDetail(runId) {
        const agentId = $("runAgentSelect")?.value || state.selectedAgentId;
        if (!agentId || !runId) return;
        const revision = runDetailRevision.issue();
        const session = sessionEpoch.capture();
        state.selectedRunId = runId;
        renderRuns();
        try {
            const detail = await api.request(`/api/agents/${encodeURIComponent(agentId)}/runs/${encodeURIComponent(runId)}`);
            if (!sessionEpoch.isCurrent(session)
                    || !runDetailRevision.isCurrent(revision)
                    || state.selectedRunId !== runId) return;
            renderRunDetail(detail);
            void loadRunSkillLoads(agentId, runId, revision, session);
        } catch (error) {
            if (!sessionEpoch.isCurrent(session)
                    || !runDetailRevision.isCurrent(revision)
                    || state.selectedRunId !== runId) return;
            renderMessage($("runDetail"), error.message, true);
        }
    }

    function renderRunDetail(detail) {
        state.runProjectOperationsPanel?.dispose?.();
        state.runProjectOperationsPanel = null;
        const run = detail?.run || {};
        const container = $("runDetail");
        container.classList.remove("is-streaming");
        const heading = element("div", {className: "panel-heading"});
        const titleGroup = element("div");
        titleGroup.append(element("p", {className: "eyebrow", text: "运行详情"}));
        titleGroup.append(element("h2", {text: `运行 ${run.id || "—"}`}));
        const projectCtx = detail?.projectContext;
        const headerActions = element("div", {className: "v3-run-detail-actions"});
        headerActions.append(statusBadge(run.status));
        if (consoleVersion === "v3") {
            if (projectCtx?.projectId && typeof openFromWorkspaceSidebar === "function") {
                const projectBtn = element("button", {className: "button ghost compact", type: "button", text: "打开所属项目"});
                projectBtn.addEventListener("click", () => {
                    void openFromWorkspaceSidebar({
                        project: {
                            id: projectCtx.projectId,
                            name: projectCtx.projectName || projectCtx.projectId,
                            source: projectCtx.source || "local",
                            state: projectCtx.state || "ACTIVE"
                        }
                    });
                });
                headerActions.append(projectBtn);
            } else {
                const chatLink = element("a", {className: "button ghost compact", text: "前往聊天"});
                chatLink.href = "/console/v3/chat.html";
                headerActions.append(chatLink);
            }
        }
        heading.append(titleGroup, headerActions);
        const inputSection = element("section", {className: "detail-section run-input-section"});
        inputSection.append(element("h3", {text: "本次输入"}), element("p", {className: "run-copy-block", text: run.input || "无输入"}));
        const outputSection = element("section", {className: "detail-section stream-output-section"});
        outputSection.append(element("h3", {text: "最终输出 · Markdown"}));
        const output = element("div", {className: "markdown-output"});
        renderMarkdown(output, run.output || "暂无输出");
        outputSection.append(output);
        const dl = definitionList([
            ["错误", run.errorMessage],
            ["错误码", run.errorCode],
            ["错误编号", run.errorId],
            ["耗时", typeof core.formatDuration === "function" ? core.formatDuration(run.durationMillis) : "—"],
            ["Token 用量", typeof core.formatTokenUsage === "function" ? core.formatTokenUsage(run) : "—"],
            ["所属项目", projectCtx ? `${projectCtx.projectName || projectCtx.projectId}（${projectCtx.source === "client" ? "配对设备项目" : "本机项目"}${projectCtx.state === "ARCHIVED" ? " · 已归档" : ""}）` : "—"],
            ["工作区", detail?.workspaceSelection?.displayName || "沿用 Agent 配置"],
            ["只读参考目录", detail?.workspaceSelection?.directory || "—"],
            ["执行主体", run.principalId],
            ["开始时间", core.formatDateTime(run.startedAt)],
            ["结束时间", core.formatDateTime(run.finishedAt)]
        ]);
        const metadataSection = element("section", {className: "detail-section run-metadata-section"});
        metadataSection.append(element("h3", {text: "运行信息"}), dl);
        const callsSection = element("section", {className: "detail-section run-tool-calls-section"});
        callsSection.id = "runToolCalls";
        callsSection.append(element("h3", {text: "工具调用"}));
        const toolCalls = Array.isArray(detail?.toolCalls) ? detail.toolCalls : [];
        if (!toolCalls.length) {
            callsSection.append(emptyState("本次运行未产生工具调用。"));
        } else {
            toolCalls.forEach((call) => callsSection.append(renderToolCall(call)));
        }
        const skillsSection = element("section", {className: "detail-section run-skill-loads-section"});
        skillsSection.id = "runSkillLoads";
        skillsSection.append(element("h3", {text: "技能读取记录"}), emptyState(core.formatSkillLoadState({loading: true})));
        container.replaceChildren(heading, inputSection, outputSection, metadataSection, callsSection, skillsSection);
        if (projectCtx?.projectId && run.id && window.CmAgentV3ProjectOperations) {
            const opsHost = element("section", {className: "detail-section run-project-operations-section"});
            container.append(opsHost);
            const session = sessionEpoch.capture();
            state.runProjectOperationsPanel = window.CmAgentV3ProjectOperations.createPanel({
                document,
                host: window,
                container: opsHost,
                api,
                isCurrent: () => sessionEpoch.isCurrent(session) && state.selectedRunId === run.id && opsHost.isConnected,
                title: "项目受控操作与对账"
            });
            const commandIds = projectCtx.source === "client"
                ? window.CmAgentV3ProjectOperations.extractCommandIds(
                    toolCalls.flatMap((call) => [call?.inputSummary || "", call?.outputSummary || ""])
                )
                : [];
            state.runProjectOperationsPanel.setContext({
                project: {
                    id: projectCtx.projectId,
                    name: projectCtx.projectName,
                    source: projectCtx.source,
                    state: projectCtx.state
                },
                runIds: [run.id],
                commandIds,
                autoLoad: true
            });
        }
        if (run.id && run.agentId && artifactManager) {
            const files = element("section", {className: "detail-section"});
            container.append(files);
            artifactManager.mount(files, `/api/agents/${encodeURIComponent(run.agentId)}/runs/${encodeURIComponent(run.id)}/artifacts`);
        }
    }

    async function loadRunSkillLoads(agentId, runId, revision, session) {
        try {
            const page = await api.request(`/api/agents/${encodeURIComponent(agentId)}/runs/${encodeURIComponent(runId)}/skill-loads?page=0&size=100`);
            if (!sessionEpoch.isCurrent(session)
                    || !runDetailRevision.isCurrent(revision)
                    || state.selectedRunId !== runId) return;
            renderRunSkillLoads(page?.items || []);
        } catch (error) {
            if (!sessionEpoch.isCurrent(session)
                    || !runDetailRevision.isCurrent(revision)
                    || state.selectedRunId !== runId) return;
            renderRunSkillLoads([], error.message);
        }
    }

    function renderRunSkillLoads(loads, errorMessage = "") {
        const section = $("runSkillLoads");
        if (!section) return;
        section.replaceChildren(element("h3", {text: "技能读取记录"}));
        if (errorMessage) {
            section.append(emptyState(core.formatSkillLoadState({loading: false, error: errorMessage, items: []})));
            return;
        }
        if (!loads.length) {
            section.append(emptyState(core.formatSkillLoadState({loading: false, error: "", items: loads})));
            return;
        }
        loads.forEach((load) => {
            const row = element("article", {className: "tool-card"});
            const heading = element("div", {className: "tool-call-heading"});
            heading.append(
                    element("strong", {text: `${load.name || "未解析技能"} · ${load.path || "—"}`}),
                    statusBadge(load.status)
            );
            const metadata = [
                `版本 v${load.versionNo || "—"}`,
                `${load.deliveredBytes ?? 0} 字节`,
                `${load.durationMillis ?? 0} ms`,
                core.formatDateTime(load.createdAt)
            ];
            if (load.errorCode || load.errorId) {
                metadata.push(`错误：${load.errorCode || "—"}${load.errorId ? ` / ${load.errorId}` : ""}`);
            }
            row.append(heading, element("p", {className: "field-help", text: metadata.join(" · ")}));
            section.append(row);
        });
    }

    function renderToolCall(call) {
        const article = element("article", {className: "tool-call"});
        const heading = element("div", {className: "tool-call-heading"});
        const titleGroup = element("div");
        titleGroup.append(
                element("p", {className: "eyebrow", text: "Tool 调用"}),
                element("h4", {text: call.toolName || "未命名 Tool"})
        );
        heading.append(titleGroup, statusBadge(call.status));
        const meta = element("div", {className: "tool-call-meta"});
        meta.append(
                toolCallMetaItem("授权状态", call.authorized ? "已授权" : "未授权"),
                toolCallMetaItem(
                        "执行耗时",
                        call.durationMillis === null || call.durationMillis === undefined ? "—" : `${call.durationMillis} ms`
                ),
                toolCallMetaItem("内容范围", "已脱敏摘要")
        );
        const payloads = element("div", {className: "tool-call-payloads"});
        payloads.append(
                renderToolCallPayload("请求输入", call.inputSummary, "未记录输入摘要。"),
                renderToolCallPayload("执行输出", call.outputSummary, "未返回输出摘要。")
        );
        if (String(call.errorMessage || "").trim()) {
            const error = renderToolCallPayload("错误信息", call.errorMessage, "");
            error.classList.add("tool-call-error-payload");
            payloads.append(error);
        }
        article.append(heading, meta, payloads);
        return article;
    }

    function toolCallMetaItem(label, value) {
        const item = element("div", {className: "tool-call-meta-item"});
        item.append(element("span", {text: label}), element("strong", {text: value}));
        return item;
    }

    function renderToolCallPayload(title, value, emptyMessage) {
        const section = element("section", {className: "tool-call-payload"});
        const formatted = formatToolCallPayload(value, emptyMessage);
        const heading = element("div", {className: "tool-call-payload-heading"});
        heading.append(element("h5", {text: title}), element("span", {text: formatted.format}));
        section.append(heading, element("pre", {className: "tool-call-payload-content", text: formatted.content}));
        return section;
    }

    function formatToolCallPayload(value, emptyMessage) {
        const content = String(value || "").trim();
        if (!content) return {content: emptyMessage, format: "无内容"};
        try {
            return {content: JSON.stringify(JSON.parse(content), null, 2), format: "JSON"};
        } catch {
            return {content, format: "文本"};
        }
    }

    async function loadAudit({append = false} = {}) {
        const path = typeof core.buildAuditQueryPath === "function"
            ? core.buildAuditQueryPath({
                limit: 20,
                cursor: append ? state.auditCursor : "",
                status: $("auditFilterStatus")?.value || "",
                eventType: $("auditFilterEventType")?.value?.trim() || "",
                principalId: $("auditFilterPrincipal")?.value?.trim() || "",
                query: $("auditFilterQuery")?.value?.trim() || "",
                from: $("auditFilterFrom")?.value || "",
                to: $("auditFilterTo")?.value || ""
            })
            : core.buildCursorPath("/api/audit-events", 20, append ? state.auditCursor : "");
        const page = await api.request(path);
        const merged = core.appendCursorPage(append ? state.auditEvents : [], page);
        state.auditEvents = merged.items;
        state.auditCursor = merged.nextCursor;
        renderAudit();
    }

    function renderAudit() {
        const container = $("auditList");
        if (!container) return;
        container.replaceChildren();
        state.auditEvents.forEach((event) => {
            const row = document.createElement("tr");
            row.append(tableCell(event.eventType));
            row.append(tableCell(`${event.resourceType || "—"} / ${event.resourceId || "—"}`));
            const statusCell = document.createElement("td");
            statusCell.append(statusBadge(event.status));
            row.append(statusCell);
            row.append(tableCell(event.principalId));
            row.append(tableCell(event.message));
            row.append(tableCell(core.formatDateTime(event.createdAt)));
            container.append(row);
        });
        $("auditEmpty").hidden = state.auditEvents.length > 0;
        $("loadMoreAuditBtn").hidden = !state.auditCursor;
        $("auditEndStatus").textContent = state.auditEvents.length && !state.auditCursor ? "已加载全部" : "";
    }

    function applyUnifiedConversationRename(updated) {
        if (!updated?.id) return;
        if (state.selectedConversationId === updated.id) {
            state.chatSource = updated;
            if ($("chatConversationTitle")) {
                $("chatConversationTitle").textContent = updated.title || "当前会话";
                $("chatConversationTitle").title = updated.title || "当前会话";
            }
            setStatus($("chatFormStatus"), "会话标题已更新。", "success");
        }
    }

    function handleUnifiedConversationDeleted(deletedId) {
        if (!deletedId) return;
        if (state.selectedConversationId === deletedId) {
            state.chatMessages = [];
            openUnifiedDraft(null).then(() => {
                setStatus($("chatFormStatus"), "当前会话已删除，已切换至新会话。", "neutral");
            }).catch((error) => setStatus($("chatFormStatus"), error.message, "error"));
        }
    }

    function findPrecedingUserPrompt(assistantMessage) {
        const list = Array.isArray(state.chatMessages) ? state.chatMessages : [];
        const index = list.findIndex((item) => item && (
            (assistantMessage.id && item.id === assistantMessage.id)
            || (assistantMessage.sequence !== undefined && item.sequence === assistantMessage.sequence)
            || item === assistantMessage
        ));
        if (index <= 0) return "";
        for (let i = index - 1; i >= 0; i -= 1) {
            if (list[i]?.role === "USER") {
                return chatMessageText(list[i]).trim();
            }
        }
        return "";
    }

    function createRegenerateButton(message) {
        const prompt = findPrecedingUserPrompt(message);
        if (!prompt) return null;
        const button = element("button", {className: "button ghost compact", type: "button", text: "重新生成"});
        button.addEventListener("click", () => {
            if (state.chatBusy || state.pendingApprovals.size) {
                setStatus($("chatFormStatus"), "当前会话正在运行或有待审批项，暂不能重新生成。", "error");
                return;
            }
            const input = $("chatInput");
            if (!input || input.disabled) return;
            input.value = prompt;
            input.dispatchEvent(new Event("input", {bubbles: true}));
            sendChatMessage();
        });
        return button;
    }

    function createEditResendButton(message) {
        const prompt = chatMessageText(message).trim();
        const button = element("button", {className: "button ghost compact", type: "button", text: "编辑重发"});
        button.addEventListener("click", () => {
            const input = $("chatInput");
            if (!input) return;
            input.value = prompt;
            input.dispatchEvent(new Event("input", {bubbles: true}));
            input.focus();
            input.scrollIntoView({block: "nearest"});
            setStatus($("chatFormStatus"), "已将历史消息填入输入框，修改后点击发送即可重新发起。", "neutral");
        });
        return button;
    }

    function downloadTextFile(filename, content, mimeType) {
        const blob = new Blob([content], {type: mimeType});
        const url = URL.createObjectURL(blob);
        const link = document.createElement("a");
        link.href = url;
        link.download = filename;
        document.body.append(link);
        try {
            link.click();
        } finally {
            link.remove();
            window.setTimeout(() => URL.revokeObjectURL(url), 1000);
        }
    }

    function exportCurrentConversationMarkdown() {
        const messages = Array.isArray(state.chatMessages) ? state.chatMessages : [];
        if (!messages.length) {
            setStatus($("chatFormStatus"), "当前会话尚无可导出的消息。", "neutral");
            return;
        }
        const title = $("chatConversationTitle")?.textContent?.trim() || "会话记录";
        const scopeLabel = $("chatCurrentAgent")?.textContent?.trim() || "";
        const markdown = core.formatConversationMarkdown({
            title,
            scopeLabel,
            exportedAt: core.formatDateTime(new Date().toISOString()),
            messages
        });
        const safeName = title.replace(/[\\/:*?"<>|]+/g, "_").slice(0, 60) || "conversation";
        downloadTextFile(`${safeName}.md`, markdown, "text/markdown;charset=utf-8");
        setStatus($("chatFormStatus"), `已导出 Markdown 文件：${safeName}.md`, "success");
    }

    function formatModelConnectivitySummary(result) {
        if (!result || typeof result !== "object") {
            return {tone: "error", message: "连通性测试未返回有效结果。"};
        }
        const base = String(result.message || (result.reachable ? "模型服务连接正常。" : "模型服务连接失败。")).trim();
        const diagnostics = [];
        if (!result.reachable && result.errorCode) diagnostics.push(`错误码：${result.errorCode}`);
        if (!result.reachable && result.errorId) diagnostics.push(`错误编号：${result.errorId}`);
        const message = diagnostics.length ? `${base}（${diagnostics.join("，")}）` : base;
        const tone = result.reachable
            ? (result.status === "CONNECTED" ? "success" : "neutral")
            : "error";
        return {tone, message};
    }

    async function testFormModelConfigConnection() {
        const providerType = $("modelConfigProviderType")?.value;
        const baseUrl = $("modelConfigBaseUrl")?.value?.trim();
        const modelName = $("modelConfigModelName")?.value?.trim() || "";
        const apiKey = $("modelConfigApiKey")?.value || "";
        const canUseSavedCredential = modelCatalogCanUseSavedCredential() && !apiKey.trim();
        const statusTarget = $("modelConnectivityStatus") || $("modelCatalogStatus");
        if (!providerType || !baseUrl || (!apiKey.trim() && !canUseSavedCredential)) {
            setStatus(statusTarget, "请先填写 Provider、服务地址和 API Key；仅未改动地址的已保存配置可使用原凭据测试。", "error");
            updateDiscoverModelCatalogButton();
            return;
        }
        const path = canUseSavedCredential
            ? `/api/model-configs/${encodeURIComponent(state.editingModelConfigId)}/test-connection`
            : "/api/model-configs/test-connection";
        const options = canUseSavedCredential ? {method: "POST"} : {
            method: "POST",
            body: JSON.stringify({providerType, baseUrl, modelName, apiKey})
        };
        try {
            await withSubmitState($("testModelConfigBtn"), async () => {
                setStatus(statusTarget, "正在测试模型服务连通性…", "neutral");
                const result = await api.request(path, options);
                const formatted = formatModelConnectivitySummary(result);
                setStatus(statusTarget, formatted.message, formatted.tone);
            });
        } catch (error) {
            setStatus(statusTarget, error.message, "error");
        } finally {
            updateDiscoverModelCatalogButton();
        }
    }

    async function testSavedModelConfigConnection(config, button) {
        if (!config?.id) return;
        const statusTarget = $("modelConnectivityStatus") || $("modelConfigFormStatus") || $("globalStatus");
        try {
            await withSubmitState(button, async () => {
                setStatus(statusTarget, `正在测试“${config.displayName || config.id}”连通性…`, "neutral");
                const result = await api.request(
                    `/api/model-configs/${encodeURIComponent(config.id)}/test-connection`,
                    {method: "POST"}
                );
                const formatted = formatModelConnectivitySummary(result);
                setStatus(statusTarget, formatted.message, formatted.tone);
            });
        } catch (error) {
            setStatus(statusTarget, error.message, "error");
        }
    }

    function exportAuditEvents(format) {
        const events = Array.isArray(state.auditEvents) ? state.auditEvents : [];
        if (!events.length) {
            setStatus($("globalStatus"), "当前筛选结果为空，暂无可导出的审计日志。", "neutral");
            return;
        }
        const stamp = new Date().toISOString().replace(/[:.]/g, "-").slice(0, 19);
        if (format === "json") {
            downloadTextFile(
                `cm-agent-audit-${stamp}.json`,
                JSON.stringify(events, null, 2),
                "application/json;charset=utf-8"
            );
            setStatus($("globalStatus"), `已导出 ${events.length} 条审计事件（JSON）。`, "success");
            return;
        }
        downloadTextFile(
            `cm-agent-audit-${stamp}.csv`,
            core.exportAuditToCsv(events),
            "text/csv;charset=utf-8"
        );
        setStatus($("globalStatus"), `已导出 ${events.length} 条审计事件（CSV）。`, "success");
    }

    function resetAuditFilters() {
        for (const id of ["auditFilterStatus", "auditFilterEventType", "auditFilterPrincipal", "auditFilterQuery", "auditFilterFrom", "auditFilterTo"]) {
            if ($(id)) $(id).value = "";
        }
        loadAudit({append: false}).catch((error) => setStatus($("globalStatus"), error.message, "error"));
    }

    function resetRunFilters() {
        for (const id of ["runFilterStatus", "runFilterQuery"]) {
            if ($(id)) $(id).value = "";
        }
        loadRuns({append: false})
            .then(() => {
                if (!$("runForm") && state.runs.length) return loadRunDetail(state.runs[0].id);
            })
            .catch((error) => setStatus($("runFormStatus"), error.message, "error"));
    }

    function statusBadge(status) {
        const meta = core.statusMeta(status);
        const badge = element("span", {className: "status-badge", text: meta.label});
        badge.dataset.tone = meta.tone;
        return badge;
    }

    function tableCell(value) {
        return element("td", {text: value === null || value === undefined || value === "" ? "—" : value});
    }

    function compactText(value, limit) {
        const text = value ? String(value).trim() : "";
        return text.length > limit ? `${text.slice(0, limit)}…` : text;
    }

    function option(value, label) {
        const node = document.createElement("option");
        node.value = value;
        node.textContent = label;
        return node;
    }

    function emptyState(message) {
        return element("p", {className: "empty-state", text: message});
    }

    function renderMessage(container, message, error = false) {
        const node = emptyState(message);
        if (error) node.dataset.tone = "error";
        container.replaceChildren(node);
    }

    function definitionList(entries) {
        const dl = document.createElement("dl");
        entries.forEach(([label, value]) => {
            dl.append(element("dt", {text: label}));
            dl.append(element("dd", {text: value === null || value === undefined || value === "" ? "—" : value}));
        });
        return dl;
    }

    function bind(id, eventName, listener) {
        const target = $(id);
        if (target) target.addEventListener(eventName, listener);
    }

    function centerActiveNavigation() {
        if (consoleVersion === "v3") return;
        const activeItem = document.querySelector("#sidebarNav .nav-item.active");
        if (!activeItem || !window.matchMedia("(max-width: 900px)").matches) return;
        // 移动端导航横向滚动，将当前页面居中可避免用户进入后续页面后看不到当前位置。
        activeItem.scrollIntoView({block: "nearest", inline: "center"});
    }

    function closeChatSessionPanel() {
        const toggle = $("chatSessionsToggle");
        if (!toggle || toggle.getAttribute("aria-expanded") !== "true") return;
        toggle.setAttribute("aria-expanded", "false");
        $("chatPage").dataset.sessionsOpen = "false";
        toggle.focus();
    }

    function bindPageControls() {
        chatUx.bind();
        bind("chatConversationSearch", "input", renderChatConversations);
        bind("chatSessionsToggle", "click", () => {
            const toggle = $("chatSessionsToggle");
            const expanded = toggle.getAttribute("aria-expanded") !== "true";
            toggle.setAttribute("aria-expanded", String(expanded));
            $("chatPage").dataset.sessionsOpen = String(expanded);
            if (expanded) $("chatAgentSelect").focus();
        });
        bind("chatApprovalHistoryToggle", "click", () => {
            const toggle = $("chatApprovalHistoryToggle");
            toggle.setAttribute("aria-expanded", String(toggle.getAttribute("aria-expanded") !== "true"));
            renderApprovalHistory();
        });
        bind("loginForm", "submit", (event) => { event.preventDefault(); login(); });
        bind("logoutBtn", "click", () => logout());
        bind("v3SidebarLogout", "click", () => logout());
        bind("agentForm", "submit", (event) => { event.preventDefault(); createAgent(); });
        bind("startAgentCreateBtn", "click", startAgentCreate);
        bind("cancelAgentEditBtn", "click", resetAgentForm);
        bind("modelConfigForm", "submit", (event) => { event.preventDefault(); submitModelConfig(); });
        bind("startModelConfigCreateBtn", "click", () => {
            resetModelConfigForm();
            $("modelConfigDisplayName")?.focus();
        });
        bind("cancelModelConfigEditBtn", "click", resetModelConfigForm);
        bind("discoverModelNamesBtn", "click", discoverModelCatalog);
        bind("testModelConfigBtn", "click", testFormModelConfigConnection);
        bind("modelConfigProviderType", "change", updateDiscoverModelCatalogButton);
        bind("modelConfigBaseUrl", "input", updateDiscoverModelCatalogButton);
        bind("modelConfigApiKey", "input", updateDiscoverModelCatalogButton);
        bind("toolForm", "submit", (event) => { event.preventDefault(); submitTool(); });
        bind("startToolCreateBtn", "click", startToolCreate);
        bind("cancelToolEditBtn", "click", () => resetToolForm());
        bind("fillHttpExampleBtn", "click", fillHttpToolExample);
        bind("addHttpParameterBtn", "click", () => addHttpParameter());
        bind("grantForm", "submit", (event) => { event.preventDefault(); grantTool(); });
        bind("debugToolForm", "submit", (event) => { event.preventDefault(); debugTool(); });
        bind("runForm", "submit", (event) => { event.preventDefault(); runAgent(); });
        bind("toolType", "change", toggleHttpConfigFields);
        bind("refreshAgentsBtn", "click", () => loadAgents().catch((error) => setStatus($("globalStatus"), error.message, "error")));
        bind("refreshModelConfigsBtn", "click", () => loadModelConfigs().catch((error) => setStatus($("globalStatus"), error.message, "error")));
        bind("refreshToolsBtn", "click", async () => {
            const session = sessionEpoch.capture();
            state.toolsLoadError = "";
            state.localExamplesLoadError = "";
            const [toolsResult] = await Promise.allSettled([
                loadTools(undefined, session),
                loadLocalExamples(undefined, false, session)
            ]);
            if (!sessionEpoch.isCurrent(session)) return;
            if (toolsResult.status === "rejected") {
                state.tools = [];
                state.selectedToolId = "";
                state.toolsLoadError = toolsResult.reason?.message || "加载失败";
                renderTools();
                updateToolOptions();
                updateDebugToolOptions();
            }
            const warning = formatPartialLoadFailures([
                ["工具列表", state.toolsLoadError],
                ["内置示例目录", state.localExamplesLoadError]
            ]);
            setStatus($("globalStatus"), warning, warning ? "error" : "neutral");
        });
        bind("refreshRunsBtn", "click", () => loadRuns({append: false}).catch((error) => setStatus($("runFormStatus"), error.message, "error")));
        bind("loadMoreRunsBtn", "click", () => loadRuns({append: true}).catch((error) => setStatus($("runFormStatus"), error.message, "error")));
        bind("runFilterForm", "submit", (event) => {
            event.preventDefault();
            loadRuns({append: false})
                .then(() => {
                    if (!$("runForm") && state.runs.length) return loadRunDetail(state.runs[0].id);
                })
                .catch((error) => setStatus($("runFormStatus"), error.message, "error"));
        });
        bind("runFilterStatus", "change", () => {
            loadRuns({append: false})
                .then(() => {
                    if (!$("runForm") && state.runs.length) return loadRunDetail(state.runs[0].id);
                })
                .catch((error) => setStatus($("runFormStatus"), error.message, "error"));
        });
        bind("runFilterResetBtn", "click", resetRunFilters);
        bind("runAgentSelect", "change", () => {
            const agentId = $("runAgentSelect").value;
            state.selectedConversationId = "";
            const tasks = [loadRuns({append: false})];
            if ($("runConversationSelect")) tasks.push(loadConversations(agentId));
            Promise.all(tasks)
                .then(() => {
                    if (!$("runForm") && state.runs.length) return loadRunDetail(state.runs[0].id);
                })
                .catch((error) => setStatus($("runFormStatus"), error.message, "error"));
        });
        bind("newConversationBtn", "click", () => createConversation()
            .catch((error) => setStatus($("runFormStatus"), error.message, "error")));
        bind("runConversationSelect", "change", () => {
            state.selectedConversationId = $("runConversationSelect").value;
            loadConversationMessages($("runAgentSelect").value, state.selectedConversationId)
                .catch((error) => setStatus($("runFormStatus"), error.message, "error"));
        });
        bind("chatForm", "submit", (event) => { event.preventDefault(); sendChatMessage(); });
        bind("chatStopBtn", "click", stopChatRun);
        bind("chatRefreshRunBtn", "click", () => {
            if (state.selectedAgentId && state.selectedConversationId) {
                loadChatMessages(state.selectedAgentId, state.selectedConversationId).catch(() => {});
            }
        });
        bind("loadMoreApprovalHistoryBtn", "click", () => loadApprovalHistory(true));
        bind("refreshApprovalHistoryBtn", "click", () => loadApprovalHistory(false));
        bind("chatAgentSelect", "change", () => {
            const agentId = $("chatAgentSelect").value;
            state.selectedAgentId = agentId;
            if (unifiedChat()) {
                // Agent 选择只作用于下一轮，活动 Run、审批和消息仍用当前会话键。
                state.unifiedNavigation?.rememberAgent(agentId);
                updateChatSendAvailability();
                void refreshChatProjectAgentTools(agentId);
                if (chatUsesWorkspace() && !state.selectedConversationId && agentId) {
                    const prev = workspaceChoice.value();
                    const prevMode = prev?.view?.selection?.mode || "";
                    const prevAttached = (prevMode === "SELECTED" || prevMode === "IMPORTED") && prev.agent && prev.agent !== agentId;
                    const prevName = prev?.view?.displayName || "已选参考资料";
                    void workspaceChoice.load(agentId, "");
                    if (prevAttached) {
                        setStatus($("chatFormStatus"), `已切换 Agent，原附加的参考资料「${prevName}」已重置，如需继续使用请重新选择。`, "neutral");
                    }
                }
                return;
            }
            state.selectedConversationId = "";
            chatUx.activate();
            if ($("chatConversationSearch")) $("chatConversationSearch").value = "";
            state.pendingApprovals.clear();
            approvalDrafts.clear();
            resetApprovalHistory();
            renderApprovalHistory();
            state.chatLoading = false;
            chatLoadRevision.invalidate();
            setActiveChatRun(null);
            state.chatCancelPending = false;
            renderChatApprovals();
            loadConversations(agentId)
                .then(() => { chatUx.activate(); return state.selectedConversationId
                    ? loadChatMessages(agentId, state.selectedConversationId)
                    : renderChatWelcome("当前 Agent 还没有会话，发送第一条消息即可开始。"); })
                .catch((error) => setStatus($("chatFormStatus"), error.message, "error"));
        });
        bindWorkspaceChoice();
        bind("installProjectToolsBtn", "click", () => { void installProjectToolCatalog(); });
        bind("v3ProjectAgentGrantReadBtn", "click", () => { void applyChatProjectAgentToolsProfile("READ_ONLY"); });
        bind("v3ProjectAgentGrantFullBtn", "click", () => { void applyChatProjectAgentToolsProfile("FULL"); });
        bind("v3ReferencedFilesClear", "click", clearReferencedProjectPaths);
        bind("v3UnifiedProjectFiles", "click", (event) => {
            if (consoleVersion !== "v3" || !state.chatProject) return;
            event.preventDefault();
            void state.unifiedNavigation?.openProjectManage?.(state.chatProject);
        });
        if (consoleVersion === "v3") {
            window.CmAgentV3Chat?.setReferenceHandler?.(addReferencedProjectPath);
            window.CmAgentV3Chat?.setClearWorkspaceHandler?.(clearWorkspaceSelection);
            window.CmAgentV3Chat?.setManageProjectHandler?.(() => {
                if (state.chatProject) void state.unifiedNavigation?.openProjectManage?.(state.chatProject);
            });
        }
        bind("newChatConversationBtn", "click", () => createChatConversation()
            .catch((error) => setStatus($("chatFormStatus"), error.message, "error")));
        bind("newChatConversationTopBtn", "click", () => createChatConversation()
            .catch((error) => setStatus($("chatFormStatus"), error.message, "error")));
        bind("chatExportMarkdownBtn", "click", exportCurrentConversationMarkdown);
        bind("refreshAuditBtn", "click", () => loadAudit({append: false}).catch((error) => setStatus($("globalStatus"), error.message, "error")));
        bind("loadMoreAuditBtn", "click", () => loadAudit({append: true}).catch((error) => setStatus($("globalStatus"), error.message, "error")));
        bind("auditFilterForm", "submit", (event) => {
            event.preventDefault();
            loadAudit({append: false}).catch((error) => setStatus($("globalStatus"), error.message, "error"));
        });
        bind("auditFilterResetBtn", "click", resetAuditFilters);
        bind("exportAuditCsvBtn", "click", () => exportAuditEvents("csv"));
        bind("exportAuditJsonBtn", "click", () => exportAuditEvents("json"));
        bind("refreshLocalClientDevicesBtn", "click", () => loadLocalClientDevices()
            .catch((error) => setStatus($("globalStatus"), error.message, "error")));
        bind("localClientPairForm", "submit", (event) => {
            event.preventDefault();
            confirmLocalClientPair().catch((error) => setStatus($("localClientPairStatus"), error.message, "error"));
        });
        bind("localClientPairPackage", "input", () => renderLocalClientPairPreview(true));
        document.querySelectorAll("[data-command-copy]").forEach((button) => {
            button.addEventListener("click", () => copyLocalClientCommand(button));
        });
        bind("chatLocalClientDevice", "change", syncChatLocalClientControls);
        document.querySelectorAll(".chat-local-client-categories input")
            .forEach((control) => control.addEventListener("change", syncChatLocalClientControls));
        document.querySelectorAll("button[data-page]").forEach((button) => button.addEventListener("click", () => navigate(button.dataset.page)));
        document.querySelectorAll("button[data-navigate]").forEach((button) => button.addEventListener("click", () => navigate(button.dataset.navigate)));
        if (consoleVersion === "v3") window.CmAgentV3?.mount?.();
        centerActiveNavigation();
    }

    function handleMultiPageLink(event) {
        if (!isMultiPage || event.defaultPrevented || event.button !== 0
                || event.metaKey || event.ctrlKey || event.shiftKey || event.altKey) {
            return;
        }
        const link = event.target.closest("a[href]");
        if (!link || link.target || link.hasAttribute("download")) return;

        const target = new URL(link.href, window.location.href);
        if (target.origin !== window.location.origin) return;
        // 同页锚点只定位现有节点，不能按跨页导航重建表单并丢失尚未保存的输入；
        // 显式滚动也兼容仅更新 hash 而不自动定位的嵌入式浏览器。
        if (target.pathname === window.location.pathname
                && target.search === window.location.search && target.hash) {
            const anchor = document.getElementById(target.hash.slice(1));
            if (anchor) {
                event.preventDefault();
                anchor.scrollIntoView({block: "start"});
            }
            return;
        }
        if (target.pathname === "/console/v1/") {
            event.preventDefault();
            logout("已切换到旧版控制台。", "/console/v1/");
            return;
        }
        const isRetiredV3Projects = typeof consoleVersion === "string" && consoleVersion === "v3"
                && target.pathname === "/console/v3/projects.html";
        if (!isRetiredV3Projects && !pageIdForPath(target.pathname)) return;
        event.preventDefault();
        loadMultiPage(`${target.pathname}${target.search}${target.hash}`).catch(reportPageNavigationError);
    }

    function handleMultiPageHistory() {
        if (!isMultiPage) return;
        const targetPath = window.location.pathname;
        if (!pageIdForPath(targetPath)) {
            window.location.reload();
            return;
        }
        loadMultiPage(`${targetPath}${window.location.search}${window.location.hash}`, {updateHistory: false})
            .catch(() => window.location.reload());
    }

    async function initializeMultiPage(workspaceTarget) {
        if (currentPage === "login") {
            return;
        }
        const initSession = sessionEpoch.capture();
        try {
            if (!state.currentUser) {
                state.currentUser = await api.request("/api/auth/me");
                if (!sessionEpoch.isCurrent(initSession)) return;
            }
            const name = state.currentUser?.displayName || state.currentUser?.principalId || "当前用户";
            if ($("currentUser")) $("currentUser").textContent = name;
            if ($("v3SidebarAccountName")) $("v3SidebarAccountName").textContent = name;
            if (typeof document !== "undefined" && typeof document.querySelectorAll === "function") {
                const permissions = Array.isArray(state.currentUser?.permissions) ? state.currentUser.permissions : [];
                document.querySelectorAll("[data-require-permission]").forEach((node) => {
                    const required = node.getAttribute("data-require-permission");
                    node.hidden = Boolean(required) && !permissions.includes(required);
                });
            }
            await loadInitialData(initSession, workspaceTarget);
        } catch (error) {
            // 刷新后 Cookie 模式没有内存 state.token；只要当前会话代际未被 401 注销，就需提示初始化异常。
            if (!sessionEpoch.isCurrent(initSession)) return;
            setStatus($("globalStatus"), error.message, "error");
        }
    }

    if (isMultiPage) {
        // 监听器挂在不会被替换的 document 上，使各独立 HTML 切换后仍能复用当前内存会话。
        document.addEventListener("click", handleMultiPageLink);
        window.addEventListener("popstate", handleMultiPageHistory);
    }
    bindPageControls();
    toggleHttpConfigFields();
    if (isMultiPage) {
        initializeMultiPage();
    } else {
        logout("请输入用户名和密码。");
    }
})();
