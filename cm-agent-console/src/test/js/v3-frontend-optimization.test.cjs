const test = require("node:test");
const assert = require("node:assert/strict");
const fs = require("node:fs");
const path = require("node:path");
const vm = require("node:vm");

const core = require("../../main/resources/META-INF/resources/assets/console-core.js");
const resourcesRoot = path.join(__dirname, "../../main/resources/META-INF/resources");
const appSource = fs.readFileSync(path.join(resourcesRoot, "assets/app.js"), "utf8");
const v3Dir = path.join(resourcesRoot, "console/v3");

function jsonResponse(status, body) {
    return {
        ok: status >= 200 && status < 300,
        status,
        headers: new Headers({"Content-Type": "application/json"}),
        text: async () => (typeof body === "string" ? body : JSON.stringify(body))
    };
}

function extractFunction(source, name) {
    const match = source.match(new RegExp(`(?:async )?function ${name}\\([^\\n]*\\) \\{[\\s\\S]*?\\n    \\}`));
    assert.ok(match, `未找到目标函数：${name}`);
    return match[0];
}

test("登录提交使用 skipUnauthorizedHandler 时 401 不触发全局注销并保留错误码与编号", async () => {
    let unauthorizedCalled = 0;
    let passedOptions = null;
    const api = core.createApiClient({
        fetchImpl: async (_path, options) => {
            passedOptions = options;
            return jsonResponse(401, {
                code: "AUTH_INVALID_CREDENTIALS",
                message: "用户名或密码错误",
                errorId: "err-login-401"
            });
        },
        getToken: () => "",
        getSessionEpoch: () => 1,
        onUnauthorized: () => { unauthorizedCalled += 1; }
    });

    await assert.rejects(
        () => api.request("/api/auth/login", {
            method: "POST",
            body: JSON.stringify({username: "admin", password: "wrong"}),
            skipUnauthorizedHandler: true
        }),
        (error) => {
            assert.equal(error.status, 401);
            assert.equal(error.code, "AUTH_INVALID_CREDENTIALS");
            assert.equal(error.errorId, "err-login-401");
            assert.match(error.message, /用户名或密码错误/);
            assert.match(error.message, /err-login-401/);
            return true;
        }
    );
    assert.equal(unauthorizedCalled, 0);
    assert.equal(Object.hasOwn(passedOptions, "skipUnauthorizedHandler"), false);
});

test("原始框架英文 5xx 与 401 错误在前端转换为可读中文并保留诊断编号", () => {
    assert.equal(
        core.formatError(500, {status: 500, error: "Internal Server Error", path: "/api/tools"}, ""),
        "请求失败(500)：服务暂时不可用，请稍后重试。"
    );
    assert.equal(
        core.formatError(500, {status: 500, error: "Internal Server Error", code: "TOOL_LIST_FAILED", errorId: "err-500"}, ""),
        "请求失败(500)：服务暂时不可用，请稍后重试（错误码：TOOL_LIST_FAILED，错误编号：err-500）"
    );
    assert.equal(
        core.formatError(401, {error: "Unauthorized"}, ""),
        "请求失败(401)：认证失败，请核对用户名和密码或重新登录"
    );
    assert.equal(core.operationAuthorizationLabel("ASK_ON_EFFECT"), "操作前询问");
    assert.equal(core.operationAuthorizationLabel("ASK_ON_RISK"), "高风险时询问");
    assert.equal(core.operationAuthorizationLabel("FULL_ACCESS"), "完全访问");
});

test("登录 401 失败后恢复按钮可用态、清空密码并提示错误，不触发全局注销", async () => {
    const loginBtn = {disabled: false, textContent: "进入工作区"};
    const loginStatus = {textContent: "", dataset: {}};
    const loginUsername = {value: "admin"};
    const loginPassword = {value: "wrong-password"};
    const elements = {loginBtn, loginStatus, loginUsername, loginPassword};
    let unauthorizedCalled = 0;
    let logoutFetchCalled = 0;

    const sessionEpoch = core.createSessionEpochGate();
    const submitStateGuard = core.createSubmitStateGuard();
    const state = {token: "", currentUser: null};
    const api = core.createApiClient({
        fetchImpl: async () => jsonResponse(401, {code: "INVALID_CREDENTIALS", message: "用户名或密码不正确", errorId: "err-401-a"}),
        getToken: () => state.token,
        getSessionEpoch: () => sessionEpoch.capture(),
        onUnauthorized: () => {
            unauthorizedCalled += 1;
            sessionEpoch.invalidate();
            submitStateGuard.invalidateAll();
        }
    });

    const context = {
        $: (id) => elements[id] || null,
        api,
        state,
        sessionEpoch,
        submitStateGuard,
        isMultiPage: true,
        workspaceChoice: {reset() {}},
        nativeWorkspaceImport: {reset() {}},
        clearServerSession: () => { logoutFetchCalled += 1; },
        redirectAfterLogin: async () => {},
        showConsole: () => {},
        loadInitialData: async () => {}
    };
    vm.createContext(context);
    vm.runInContext([
        extractFunction(appSource, "setStatus"),
        extractFunction(appSource, "withSubmitState"),
        extractFunction(appSource, "login")
    ].join("\n"), context);

    await context.login();

    assert.equal(unauthorizedCalled, 0);
    assert.equal(logoutFetchCalled, 0);
    assert.equal(loginBtn.disabled, false);
    assert.equal(loginBtn.textContent, "进入工作区");
    assert.equal(loginPassword.value, "");
    assert.equal(loginStatus.dataset.tone, "error");
    assert.match(loginStatus.textContent, /用户名或密码不正确/);
    assert.match(loginStatus.textContent, /err-401-a/);
});

test("Cookie 模式刷新后非 401 启动异常展示到 globalStatus，401 注销后不再闪烁报错", async () => {
    const globalStatus = {textContent: "", dataset: {}, hidden: true};
    const currentUser = {textContent: "—"};
    const sessionEpoch = core.createSessionEpochGate();
    const state = {token: "", currentUser: null};

    const context = {
        $: (id) => ({globalStatus, currentUser})[id] || null,
        currentPage: "overviewPage",
        state,
        sessionEpoch,
        api: {
            request: async () => {
                throw new Error("请求失败(503)：服务暂时不可用，请稍后重试。");
            }
        },
        loadInitialData: async () => {}
    };
    vm.createContext(context);
    vm.runInContext([
        extractFunction(appSource, "setStatus"),
        extractFunction(appSource, "initializeMultiPage")
    ].join("\n"), context);

    await context.initializeMultiPage();
    assert.equal(globalStatus.hidden, false);
    assert.equal(globalStatus.dataset.tone, "error");
    assert.match(globalStatus.textContent, /503/);

    // 401 注销会使会话代际失效，初始化 catch 不再覆盖界面。
    globalStatus.textContent = "";
    globalStatus.hidden = true;
    context.api.request = async () => {
        sessionEpoch.invalidate();
        throw new Error("未登录或令牌已失效，请重新登录。");
    };
    await context.initializeMultiPage();
    assert.equal(globalStatus.textContent, "");
    assert.equal(globalStatus.hidden, true);
});

test("总览、Agent 与工具页在 /api/tools 500 时局部降级而非阻断或显示伪造零值", async () => {
    const sessionEpoch = core.createSessionEpochGate();
    const state = {
        agents: [],
        tools: [],
        localExamples: [],
        modelConfigs: [],
        runs: [],
        selectedAgentId: "",
        selectedAgent: null,
        selectedToolId: "",
        agentsLoadError: "",
        modelConfigsLoadError: "",
        toolsLoadError: "",
        localExamplesLoadError: "",
        runsLoadError: ""
    };
    let overviewUpdated = 0;
    let runsLoaded = 0;
    let agentsLoaded = 0;
    let toolsRendered = 0;
    const context = {
        URLSearchParams,
        window: {location: {search: ""}},
        $: () => null,
        currentPage: "overviewPage",
        state,
        sessionEpoch,
        hasWorkspaceSidebar: () => false,
        initializeWorkspaceSidebar: () => {},
        loadAgents: async () => {
            agentsLoaded += 1;
            state.agents = [{id: "a1", name: "测试 Agent"}];
            state.selectedAgentId = "a1";
            return true;
        },
        loadTools: async () => {
            throw new Error("请求失败(500)：服务暂时不可用，请稍后重试。");
        },
        loadModelConfigs: async () => {
            state.modelConfigs = [{id: "m1", enabled: true}];
            return true;
        },
        loadLocalExamples: async () => {
            state.localExamplesLoadError = "请求失败(500)：服务暂时不可用，请稍后重试。";
            return false;
        },
        loadRuns: async () => {
            runsLoaded += 1;
            state.runs = [{id: "r1", agentId: "a1", status: "SUCCEEDED"}];
        },
        updateOverview: () => { overviewUpdated += 1; },
        renderAgents: () => {},
        updateAgentModelOptions: () => {},
        updateAgentOptions: () => {},
        renderTools: () => { toolsRendered += 1; },
        updateToolOptions: () => {},
        updateDebugToolOptions: () => {}
    };
    vm.createContext(context);
    vm.runInContext([
        extractFunction(appSource, "formatPartialLoadFailures"),
        extractFunction(appSource, "loadCurrentPage")
    ].join("\n"), context);

    const overviewWarning = await context.loadCurrentPage(sessionEpoch.capture());
    assert.equal(runsLoaded, 1);
    assert.equal(overviewUpdated, 1);
    assert.match(state.toolsLoadError, /500/);
    assert.match(overviewWarning, /工具列表/);

    context.currentPage = "agentsPage";
    const agentsWarning = await context.loadCurrentPage(sessionEpoch.capture());
    assert.equal(agentsLoaded, 2);
    assert.match(agentsWarning, /工具目录/);

    context.currentPage = "toolsPage";
    const toolsWarning = await context.loadCurrentPage(sessionEpoch.capture());
    assert.equal(toolsRendered, 1);
    assert.match(toolsWarning, /工具列表/);
    assert.match(toolsWarning, /内置示例目录/);
});

test("跨页导航 loadMultiPage 与 handleMultiPageLink 保留查询参数和锚点并仅用纯 pathname 拉取文档", async () => {
    const header = appSource.slice(appSource.indexOf("const consoleVersion ="), appSource.indexOf("const HTTP_TOOL_FORM_EXAMPLE"));
    const fetched = [];
    const pushed = [];
    let scrolledToAnchor = 0;
    const anchorNode = {scrollIntoView: () => { scrolledToAnchor += 1; }};
    const invalidate = {invalidate() {}, invalidateAll() {}};
    const context = {
        URL,
        URLSearchParams,
        window: {
            fetch: async (url) => {
                fetched.push(url);
                return {ok: true, text: async () => url};
            },
            scrollTo() {},
            location: new URL("http://localhost:8080/console/v3/chat.html"),
            history: {
                pushState(_s, _t, url) { pushed.push(url); },
                replaceState(_s, _t, url) { pushed.push(url); }
            },
            CmAgentV3: {dispose() {}}
        },
        document: {
            body: {dataset: {consoleVersion: "v3", page: "chatPage"}, replaceChildren() {}},
            importNode: (node) => node,
            getElementById: (id) => (id === "modelConfigForm" ? anchorNode : null)
        },
        DOMParser: class {
            parseFromString(url) {
                return {
                    body: {dataset: {consoleVersion: "v3", page: context.pageIdForPath(url)}, children: [{tagName: "MAIN"}]},
                    title: url
                };
            }
        },
        workspaceChoice: {reset() {}},
        nativeWorkspaceImport: {reset() {}},
        artifactManager: {dispose() {}},
        chatUx: {reset() {}},
        state: {},
        pageNavigationRevision: 0,
        sessionEpoch: invalidate,
        bindPageControls() {},
        toggleHttpConfigFields() {},
        initializeMultiPage: async () => {},
        reportPageNavigationError: () => {},
        logout: () => {}
    };
    for (const key of ["submitStateGuard", "toolLoadRevision", "agentDetailRevision", "modelConfigLoadRevision",
        "modelConfigDetailRevision", "modelCatalogDiscoveryRevision", "localClientLoadRevision",
        "localExampleLoadRevision", "localExampleInstallRevision"]) {
        context[key] = invalidate;
    }
    vm.createContext(context);
    vm.runInContext([
        header,
        extractFunction(appSource, "pageIdForPath"),
        extractFunction(appSource, "disposeSkillPages"),
        extractFunction(appSource, "loadMultiPage"),
        extractFunction(appSource, "handleMultiPageLink")
    ].join("\n"), context);

    await context.loadMultiPage("/console/v3/runs.html?agentId=a1&runId=r9");
    assert.equal(fetched.at(-1), "/console/v3/runs.html");
    assert.equal(pushed.at(-1), "/console/v3/runs.html?agentId=a1&runId=r9");

    await context.loadMultiPage("/console/v3/model-configs.html#modelConfigForm");
    assert.equal(fetched.at(-1), "/console/v3/model-configs.html");
    assert.equal(pushed.at(-1), "/console/v3/model-configs.html#modelConfigForm");
    assert.equal(scrolledToAnchor, 1);

    let prevented = false;
    context.handleMultiPageLink({
        button: 0,
        target: {closest: () => ({href: "http://localhost:8080/console/v3/projects.html?projectId=p-42", hasAttribute: () => false})},
        preventDefault: () => { prevented = true; }
    });
    await new Promise((resolve) => setImmediate(resolve));
    assert.equal(prevented, true);
    assert.equal(fetched.at(-1), "/console/v3/chat.html");
    assert.equal(pushed.at(-1), "/console/v3/chat.html?projectId=p-42");
});

test("V3 静态壳层已完成样式瘦身、脚本 defer、顶栏统一、独立项目管理页下线与工具目录迁移", () => {
    const allPages = ["login", "overview", "agents", "model-configs", "tools", "skills", "local-client", "chat", "runs", "audit", "settings"];
    const nonChatPages = ["overview", "agents", "model-configs", "tools", "skills", "local-client", "runs", "audit", "settings"];
    assert.equal(fs.existsSync(path.join(v3Dir, "projects.html")), false, "V3 不应保留独立 projects.html 页面");
    for (const page of allPages) {
        const html = fs.readFileSync(path.join(v3Dir, `${page}.html`), "utf8");
        assert.doesNotMatch(html, /\/console\/v2\/assets\/[^"]+\.css/, `${page}.html 不应再引入冗余 V2 CSS`);
        assert.doesNotMatch(html, /href="\/console\/v3\/projects\.html"/, `${page}.html 顶栏或页面不应再保留独立项目管理页导航链接`);
        const deferScripts = Array.from(html.matchAll(/<script\s+src="([^"]+)"\s+defer><\/script>/g), (m) => m[1]);
        assert.equal(deferScripts.length, 16, `${page}.html 的 16 个预载脚本均应使用 defer`);
    }
    for (const page of nonChatPages) {
        const html = fs.readFileSync(path.join(v3Dir, `${page}.html`), "utf8");
        assert.doesNotMatch(html, /id="v3ContextToggle"|id="v3ContextPanel"|class="user-avatar"/, `${page}.html 不应保留聊天专属上下文控件或静态头像`);
    }
    const localClientHtml = fs.readFileSync(path.join(v3Dir, "local-client.html"), "utf8");
    assert.doesNotMatch(localClientHtml, /控制台服务已连接|class="online-dot"/);
    const toolsHtml = fs.readFileSync(path.join(v3Dir, "tools.html"), "utf8");
    assert.match(toolsHtml, /id="projectToolCatalogSection"/);
    assert.match(toolsHtml, /id="installProjectToolsBtn"/);
    const chatHtml = fs.readFileSync(path.join(v3Dir, "chat.html"), "utf8");
    assert.match(chatHtml, /<button[^>]+id="v3UnifiedProjectFiles"/);
    assert.match(chatHtml, />操作前询问<\/option>/);
    assert.match(chatHtml, />高风险时询问<\/option>/);
    assert.match(chatHtml, />完全访问<\/option>/);
    const modelConfigsHtml = fs.readFileSync(path.join(v3Dir, "model-configs.html"), "utf8");
    assert.match(modelConfigsHtml, /id="startModelConfigCreateBtn"/);

    const workspaceCss = fs.readFileSync(path.join(v3Dir, "assets/workspace.css"), "utf8");
    assert.match(workspaceCss, /--v3-hover:/);
    assert.match(workspaceCss, /--error:/);
    assert.match(workspaceCss, /--border-control:/);
    assert.doesNotMatch(workspaceCss, /\.chat-welcome::before/);
    assert.match(workspaceCss, /-webkit-appearance:\s*none/);
    assert.match(workspaceCss, /select::picker-icon\s*\{\s*display:\s*none;\s*\}/);
    assert.match(workspaceCss, /white-space:\s*nowrap;/);
    assert.match(workspaceCss, /#runsPage\.runs-page\s*\{\s*align-content:\s*start;\s*grid-auto-rows:\s*max-content;/);
    assert.doesNotMatch(workspaceCss, /body\[data-console-version="v3"\] \*,/);

    const chatWorkspaceCss = fs.readFileSync(path.join(v3Dir, "assets/chat-workspace.css"), "utf8");
    assert.match(chatWorkspaceCss, /\.v3-workbench-header[\s\S]*?overflow:\s*hidden;/);
    assert.match(chatWorkspaceCss, /\.v3-workbench-tabs[\s\S]*?flex:\s*0 1 auto;/);

    const compatCss = fs.readFileSync(path.join(v3Dir, "assets/compatibility.css"), "utf8");
    assert.match(compatCss, /#auditPage \.data-table\s*\{\s*width:\s*100%;\s*min-width:\s*720px;/);
    assert.match(compatCss, /#skillsPage \.sandbox-management-grid \.panel-heading h2\s*\{\s*white-space:\s*nowrap;/);
    assert.match(compatCss, /\.management-grid > \.panel:first-child \.resource-list[\s\S]*?grid-auto-rows:\s*max-content;/);
    assert.match(compatCss, /#skillsPage \.skill-resource-description[\s\S]*?-webkit-line-clamp:\s*2;/);
    assert.doesNotMatch(compatCss, /var\(--line\b|var\(--accent-soft\b/);
});

test("V3 二轮样式收敛已清除 V2 蓝色硬编码、统一焦点与运行态覆盖并同步升级缓存版本", () => {
    const allPages = ["login", "overview", "agents", "model-configs", "tools", "skills", "local-client", "chat", "runs", "audit", "settings"];
    for (const page of allPages) {
        const html = fs.readFileSync(path.join(v3Dir, `${page}.html`), "utf8");
        assert.match(html, /compatibility\.css\?v=3\.2\.0/, `${page}.html 应引用 compatibility.css?v=3.2.0`);
        assert.match(html, /workspace\.css\?v=3\.8\.0/, `${page}.html 应引用 workspace.css?v=3.8.0`);
        assert.match(html, /chat-workspace\.css\?v=3\.14\.0/, `${page}.html 应引用 chat-workspace.css?v=3.14.0`);
        assert.match(html, /project-file-preview\.css\?v=3\.10\.0/, `${page}.html 应引用 project-file-preview.css?v=3.10.0`);
        assert.match(html, /system-settings\.css\?v=3\.1\.0/, `${page}.html 应引用 system-settings.css?v=3.1.0`);
        assert.match(html, /console-core\.js\?v=2\.0\.25/, `${page}.html 应引用 console-core.js?v=2.0.25`);
        assert.match(html, /chat-navigation\.js\?v=3\.7\.0/, `${page}.html 应引用 chat-navigation.js?v=3.7.0`);
        assert.match(html, /project-file-preview\.js\?v=3\.11\.0/, `${page}.html 应引用 project-file-preview.js?v=3.11.0`);
        assert.match(html, /project-operations\.js\?v=3\.1\.0/, `${page}.html 应引用 project-operations.js?v=3.1.0`);
        assert.match(html, /chat-workspace\.js\?v=3\.13\.0/, `${page}.html 应引用 chat-workspace.js?v=3.13.0`);
        assert.match(html, /system-settings\.js\?v=3\.1\.0/, `${page}.html 应引用 system-settings.js?v=3.1.0`);
        assert.match(html, /app\.js\?v=2\.0\.61/, `${page}.html 应引用 app.js?v=2.0.61`);
    }

    const compatCss = fs.readFileSync(path.join(v3Dir, "assets/compatibility.css"), "utf8");
    assert.doesNotMatch(
        compatCss,
        /#(?:eef4ff|a9c4ef|2865d8|1e50b0|f2f6ff|172238|1b3558|1d426f|f0f4f9|dbe5f3|d8e3f0|f7faff|f8fbff)\b/i,
        "compatibility.css 不应残留 V2 蓝底选中态或深海军蓝硬编码色值"
    );
    assert.doesNotMatch(
        compatCss,
        /rgba\(\s*(?:23,\s*34,\s*56|27,\s*61,\s*110|15,\s*27,\s*48)/,
        "compatibility.css 不应残留 V2 海军蓝阴影或遮罩"
    );
    assert.match(
        compatCss,
        /#projectsPage \.local-project-list-panel\s*\{[\s\S]*?height:\s*auto;[\s\S]*?max-height:\s*calc\(100dvh - 150px\);/,
        "项目管理页左栏应使用自适应高度与底部留白，避免短视口裁切项目会话"
    );
    assert.match(
        compatCss,
        /#projectsPage \.project-picker-section \.resource-list[\s\S]*?grid-auto-rows:\s*max-content;/,
        "项目管理页左栏列表应固定内容行高防止纵向挤压"
    );

    const workspaceCss = fs.readFileSync(path.join(v3Dir, "assets/workspace.css"), "utf8");
    assert.match(workspaceCss, /--v3-focus:\s*#6b73a3;/);
    assert.match(workspaceCss, /\.user-actions\s*\{[^}]*color:\s*var\(--v3-muted\);/);
    assert.match(workspaceCss, /\.nav-item\.active\s*\{[^}]*box-shadow:\s*none;/);
    assert.match(workspaceCss, /#runsPage \.run-toolbar\s*\{[^}]*box-shadow:\s*none;/);
    assert.match(workspaceCss, /\.runs-output-panel \.markdown-output[\s\S]*?background:\s*var\(--v3-side\);/);
    assert.match(workspaceCss, /\.field-help code\s*\{[^}]*background:\s*var\(--v3-surface\);/);

    const chatWorkspaceCss = fs.readFileSync(path.join(v3Dir, "assets/chat-workspace.css"), "utf8");
    assert.match(chatWorkspaceCss, /\.v3-workbench-search\s*\{[^}]*border-radius:\s*10px;/);
    assert.match(chatWorkspaceCss, /\.v3-workbench-tile\s*\{[^}]*border-radius:\s*10px;/);
    assert.doesNotMatch(chatWorkspaceCss, /#dcdce1|#9b9ba8|#8a5819/i);

    const previewCss = fs.readFileSync(path.join(v3Dir, "assets/project-file-preview.css"), "utf8");
    assert.match(previewCss, /var\(--error/);
    assert.doesNotMatch(previewCss, /#a83c3c/i);
});

function createMarkdownTestHarness() {
    function makeNode(tag) {
        const node = {
            tag,
            className: "",
            dataset: {},
            children: [],
            scrollLeft: 0,
            _text: "",
            get textContent() {
                if (!this.children.length) return this._text;
                return this.children.map((c) => c.textContent).join("");
            },
            set textContent(value) {
                this.children = [];
                this._text = String(value ?? "");
            },
            append(...items) {
                for (const item of items) {
                    if (item == null) continue;
                    if (item.tag === "#fragment") this.children.push(...item.children);
                    else this.children.push(item);
                }
            },
            replaceChildren(...items) {
                this.children = [];
                this._text = "";
                this.append(...items);
            },
            querySelectorAll(selector) {
                const classes = selector.split(",").map((part) => part.trim().replace(/^\./, ""));
                const hits = [];
                const walk = (n) => {
                    for (const child of n.children || []) {
                        const cls = String(child.className || "").split(/\s+/);
                        if (classes.some((c) => cls.includes(c))) hits.push(child);
                        walk(child);
                    }
                };
                walk(this);
                return hits;
            }
        };
        return node;
    }

    const slice = appSource.slice(
        appSource.indexOf("function createStreamTextAccumulator()"),
        appSource.indexOf("async function loadRuns(")
    );
    const context = {
        URL,
        window: {location: {origin: "http://localhost:8080"}},
        document: {
            createDocumentFragment: () => makeNode("#fragment"),
            createElement: (tag) => makeNode(tag),
            createTextNode: (value) => ({tag: "#text", textContent: String(value ?? ""), children: []})
        },
        element: (tag, attrs = {}) => {
            const node = makeNode(tag);
            if (attrs.className) node.className = attrs.className;
            if (attrs.text !== undefined) node.textContent = attrs.text;
            return node;
        }
    };
    vm.createContext(context);
    vm.runInContext(
        `${slice}; globalThis.md = {createStreamTextAccumulator, createStreamingMarkdownRenderer, renderMarkdown, completeStreamingInline};`,
        context
    );
    return {md: context.md, makeNode};
}

test("流式 Markdown 与代码块在未返回完整前即可稳定渲染，无半截围栏与行内标记闪烁", () => {
    const {md, makeNode} = createMarkdownTestHarness();
    const root = makeNode("div");

    // 1. 多块切换自动补段落换行，避免后一块代码围栏粘在前一块末尾无法识别。
    const acc = md.createStreamTextAccumulator();
    acc.append({replyId: "r1", blockId: "b1", delta: "请看示例："});
    const merged = acc.append({replyId: "r2", blockId: "b2", delta: "```java\npublic class Demo {\n    int v = 1;\n`"});
    md.renderMarkdown(root, merged, {streaming: true});
    assert.equal(root.children.length, 2);
    assert.equal(root.children[0].tag, "p");
    assert.equal(root.children[0].textContent, "请看示例：");
    assert.equal(root.children[1].tag, "pre");
    assert.equal(root.children[1].dataset.language, "java");
    assert.equal(root.children[1].dataset.streaming, "true");
    // 末尾尚未输完的半截闭合围栏 ` 不应混入代码正文。
    assert.equal(root.children[1].children[0].textContent, "public class Demo {\n    int v = 1;");

    // 2. 支持 4 反引号嵌套围栏（Markdown 包裹代码块）与 ~~~ 围栏。
    md.renderMarkdown(root, "````markdown\n```js\nconst a = 1;\n```\n````\n\n~~~python\ndef f():\n    return 1\n~~~");
    assert.equal(root.children.length, 2);
    assert.equal(root.children[0].dataset.language, "markdown");
    assert.equal(root.children[0].children[0].textContent, "```js\nconst a = 1;\n```");
    assert.equal(root.children[1].dataset.language, "python");
    assert.equal(root.children[1].children[0].textContent, "def f():\n    return 1");

    // 3. 流式半截行内加粗、行内代码、链接及单词内部下划线不闪烁错乱。
    md.renderMarkdown(root, "查看 **核心结论*", {streaming: true});
    assert.equal(root.children[0].children[1].tag, "strong");
    assert.equal(root.children[0].children[1].textContent, "核心结论");

    md.renderMarkdown(root, "运行 `mvn -pl cm_agent_server test", {streaming: true});
    assert.equal(root.children[0].children[1].tag, "code");
    assert.equal(root.children[0].children[1].textContent, "mvn -pl cm_agent_server test");

    md.renderMarkdown(root, "参考 [接口文档](https://example.com/api/v1", {streaming: true});
    assert.equal(root.children[0].textContent, "参考 接口文档");

    md.renderMarkdown(root, "配置 CM_AGENT_PROFILE 与 my_var_name 即可");
    assert.equal(root.children[0].children.some((n) => n.tag === "em"), false);

    // 4. 流式半截表格分隔行立即渲染为 table，且不把末尾孤立开启围栏 `` 粘进上一段。
    md.renderMarkdown(root, "| 字段 | 说明 |\n| --- | -", {streaming: true});
    assert.equal(root.children[0].className, "markdown-table-scroll");
    assert.equal(root.children[0].children[0].tag, "table");

    md.renderMarkdown(root, "上一段正文\n``", {streaming: true});
    assert.equal(root.children.length, 1);
    assert.equal(root.children[0].textContent, "上一段正文");

    // 5. 重绘前后保留代码块横向滚动位置，且拒绝 javascript: 协议链接。
    md.renderMarkdown(root, "```js\nconst longLine = 1;\n", {streaming: true});
    root.children[0].scrollLeft = 128;
    md.renderMarkdown(root, "```js\nconst longLine = 1;\nconst next = 2;\n", {streaming: true});
    assert.equal(root.children[0].scrollLeft, 128);

    md.renderMarkdown(root, "[危险](javascript:alert(1))");
    assert.equal(root.children[0].children.some((n) => n.tag === "a"), false);
});

test("V3 普通会话参考资料卡片呈现真实元数据、固定锁定规则并修复新会话换目录禁用态", () => {
    const node = (extra = {}) => ({
        textContent: "", hidden: false, disabled: false, dataset: {}, value: "",
        classList: {toggle() {}}, ...extra
    });
    const elements = {
        chatWorkspaceSummary: node(),
        chatWorkspaceStatus: node(),
        chatWorkspaceChoose: node(),
        chatWorkspaceReload: node(),
        chatWorkspaceNew: node({hidden: true}),
        v3OrdinaryWorkspaceContext: node(),
        v3WorkspaceLockBadge: node({hidden: true}),
        v3WorkspaceMeta: node({hidden: true}),
        v3WorkspaceSource: node(),
        v3WorkspaceBindingState: node(),
        v3WorkspaceBudgetRow: node({hidden: true}),
        v3WorkspaceBudget: node(),
        v3WorkspaceHint: node(),
        chatSendBtn: node(),
        chatInput: node(),
        chatStopBtn: node({hidden: true}),
        chatLiveStatus: node(),
        chatAgentSelect: node({value: "agent-1"}),
        v3ChatScopeLabel: node({hidden: true}),
        chatCurrentAgent: node(),
        v3UnifiedProjectContext: node({hidden: true}),
        v3OrdinaryClientContext: node(),
        v3UnifiedProjectModeRow: node({hidden: true}),
        v3UnifiedProjectFiles: node({href: ""}),
        chatLocalClientDevice: node({value: "", selectedOptions: []})
    };
    const state = {
        chatBusy: false, chatLoading: true, activeChatRun: null, chatProject: null, chatSource: null,
        selectedConversationId: "conv-1", referencedProjectPaths: [],
        pendingApprovals: new Map(), approvalSubmissions: new Set(), approvalHistory: [],
        approvalFeedback: new Map(), chatCancelPending: false, agents: []
    };
    let currentChoice = {
        agent: "agent-1", conversation: "conv-1", loading: false, error: "",
        catalog: {enabled: true, readOnly: true, items: [], maxFiles: 4, maxTotalBytes: 32768},
        view: {
            selection: {mode: "SELECTED", workspaceId: "ws-1"},
            displayName: "产品规范", directory: "docs/spec", version: 2,
            editable: false, available: true
        }
    };
    const setFilesCalls = [];
    const setWorkspaceCalls = [];
    const context = {
        $: (id) => elements[id] || null,
        document: {body: {dataset: {}}},
        window: {
            CmAgentV3ConversationNavigation: {
                headersFor: (project) => project?.source === "local" ? {"X-CM-Agent-Local-Project": "1"}
                    : project?.source === "client" ? {"X-CM-Agent-Client-Project": "1"} : {}
            },
            CmAgentV3Chat: {
                setFilesProject: (project) => setFilesCalls.push(project),
                setWorkspaceFiles: (target, access) => setWorkspaceCalls.push({target, access})
            }
        },
        state,
        URLSearchParams,
        sessionEpoch: {capture: () => 1, isCurrent: () => true},
        workspaceChoice: {value: () => currentChoice, ready: () => true},
        nativeWorkspaceImport: {activate() {}},
        chatUx: {isUnknown: () => false, enabled: () => false},
        unifiedChat: () => true,
        chatWorkspaceAgent: () => currentChoice.agent,
        api: {request: () => {}},
        renderReferencedProjectPaths: () => {},
        shortIdentifier: (id) => id
    };
    vm.runInNewContext([
        extractFunction(appSource, "chatUsesWorkspace"),
        extractFunction(appSource, "formatWorkspaceBytes"),
        extractFunction(appSource, "syncWorkspaceFilesPreview"),
        extractFunction(appSource, "renderWorkspaceChoice"),
        extractFunction(appSource, "updateChatSendAvailability"),
        extractFunction(appSource, "updateUnifiedProjectContext"),
        "this.renderWorkspaceChoice = renderWorkspaceChoice;",
        "this.updateChatSendAvailability = updateChatSendAvailability;",
        "this.updateUnifiedProjectContext = updateUnifiedProjectContext;"
    ].join("\n"), context);

    // 1. 首条消息后锁定态：先在 chatLoading=true 期间渲染，再模拟加载完成，验证按钮解除禁用且元数据与只读预览目标准确。
    context.renderWorkspaceChoice();
    assert.equal(elements.v3OrdinaryWorkspaceContext.dataset.workspaceState, "locked");
    assert.equal(elements.v3WorkspaceLockBadge.textContent, "已固定 · 不可更换");
    assert.equal(elements.v3WorkspaceLockBadge.dataset.tone, "locked");
    assert.equal(elements.v3WorkspaceSource.textContent, "服务器登记目录（docs/spec）");
    assert.match(elements.v3WorkspaceBindingState.textContent, /不允许中途更换/);
    assert.equal(elements.v3WorkspaceBudgetRow.hidden, false);
    assert.equal(elements.v3WorkspaceBudget.textContent, "单轮最多 4 个文件 · 总计 ≤ 32 KiB");
    assert.equal(elements.chatWorkspaceChoose.disabled, true);
    assert.equal(elements.chatWorkspaceNew.hidden, false);
    assert.equal(elements.chatWorkspaceNew.disabled, true, "加载期间保持禁用");
    assert.equal(setWorkspaceCalls.at(-1).target.source, "workspace");
    assert.equal(setWorkspaceCalls.at(-1).target.endpoint, "/api/agents/agent-1/conversations/conv-1/workspace");
    assert.equal(setWorkspaceCalls.at(-1).target.baseParams, null);
    assert.equal(setWorkspaceCalls.at(-1).target.sourceLabel, "登记目录");

    state.chatLoading = false;
    context.updateChatSendAvailability();
    assert.equal(elements.chatWorkspaceNew.disabled, false, "加载结束后应立即恢复可用，无需手动重新读取");

    // 2. 首条消息前草稿态 SELECTED 指向 /workspaces 预览端点；NONE 模式清空预览目标且不显示读取预算。
    state.selectedConversationId = "";
    currentChoice = {
        ...currentChoice,
        conversation: "",
        view: {selection: {mode: "SELECTED", workspaceId: "ws-1"}, displayName: "产品规范", directory: "docs/spec", version: 0, editable: true, available: true}
    };
    context.renderWorkspaceChoice();
    assert.equal(setWorkspaceCalls.at(-1).target.endpoint, "/api/agents/agent-1/workspaces");
    assert.deepEqual({...setWorkspaceCalls.at(-1).target.baseParams}, {mode: "SELECTED", workspaceId: "ws-1"});

    currentChoice = {
        ...currentChoice,
        view: {selection: {mode: "NONE", workspaceId: null}, displayName: "不使用工作区", directory: "", version: 0, editable: true, available: true}
    };
    context.renderWorkspaceChoice();
    assert.equal(elements.v3OrdinaryWorkspaceContext.dataset.workspaceState, "editable");
    assert.equal(elements.v3WorkspaceLockBadge.textContent, "首条消息前可配置");
    assert.equal(elements.v3WorkspaceSource.textContent, "不使用参考资料");
    assert.equal(elements.v3WorkspaceBudgetRow.hidden, true);
    assert.equal(elements.chatWorkspaceChoose.disabled, false);
    assert.equal(elements.chatWorkspaceNew.hidden, true);
    assert.equal(setWorkspaceCalls.at(-1).target, null);

    // 3. 项目会话双槽位：活动本地项目草稿支持叠加 SELECTED 项目外参考并携带项目请求头；历史原生无 Agent 项目会话显示 unsupported 且不阻断发送。
    context.updateUnifiedProjectContext();
    assert.equal(context.document.body.dataset.chatScope, "ordinary");
    state.chatProject = {id: "p1", name: "aihub", source: "local", state: "ACTIVE"};
    state.selectedConversationId = "";
    currentChoice = {
        ...currentChoice,
        conversation: "",
        view: {selection: {mode: "SELECTED", workspaceId: "ws-1"}, displayName: "产品规范", directory: "docs/spec", version: 0, editable: true, available: true}
    };
    context.updateUnifiedProjectContext();
    assert.equal(context.document.body.dataset.chatScope, "project-local");
    assert.equal(elements.v3OrdinaryWorkspaceContext.hidden, false);
    assert.equal(setWorkspaceCalls.at(-1).target.endpoint, "/api/agents/agent-1/workspaces");
    assert.deepEqual({...setWorkspaceCalls.at(-1).access.headers}, {"X-CM-Agent-Local-Project": "1"});

    // 原生无 Agent 项目会话（chatSource.agentId === null）进入 unsupported 只读提示。
    state.selectedConversationId = "conv-native";
    state.chatSource = {id: "conv-native", agentId: null};
    context.updateUnifiedProjectContext();
    assert.equal(elements.v3OrdinaryWorkspaceContext.dataset.workspaceState, "unsupported");
    assert.equal(setWorkspaceCalls.at(-1).target, null);
    assert.equal(elements.chatSendBtn.disabled, false, "原生项目会话无额外参考资料不应禁用发送");

    state.chatProject = {id: "cp1", name: "win-box", source: "client", state: "ACTIVE"};
    state.selectedConversationId = "";
    context.updateUnifiedProjectContext();
    assert.equal(context.document.body.dataset.chatScope, "project-client");
    assert.equal(elements.v3OrdinaryWorkspaceContext.dataset.workspaceState, "unsupported");
    assert.equal(setFilesCalls.length, 4);

    // 4. 样式防回归：消除 220px 垂直留白、锁定态隐藏选择目录，且支持分段切换、额外参考芯片栏与弹窗分段控件。
    const chatWorkspaceCss = fs.readFileSync(path.join(v3Dir, "assets/chat-workspace.css"), "utf8");
    assert.match(chatWorkspaceCss, /\.chat-workspace-bar > div\s*\{\s*flex:\s*0 0 auto;\s*min-width:\s*0;\s*\}/);
    assert.match(chatWorkspaceCss, /\.v3-reference-card\[data-workspace-state="locked"\] #chatWorkspaceChoose/);
    assert.match(chatWorkspaceCss, /\.v3-referenced-file-chip/);
    assert.match(chatWorkspaceCss, /\.v3-extra-reference-chip/);
    assert.match(chatWorkspaceCss, /\.workspace-source-switch \.button\[aria-pressed="true"\]/);
    const previewCss = fs.readFileSync(path.join(v3Dir, "assets/project-file-preview.css"), "utf8");
    assert.match(previewCss, /#v3ContextBody:has\(#v3WorkbenchFiles:not\(\[hidden\]\) \.v3-workbench-project-files:not\(\[hidden\]\) \.v3-file-browser:not\(\[hidden\]\)\)/);
    assert.match(previewCss, /\.v3-file-browser\[data-file-variant="workspace"\]/);
    assert.match(previewCss, /\.v3-files-subtabs/);
    assert.match(previewCss, /\.v3-extra-ref-dock/);
    assert.match(previewCss, /\.v3-file-auto-inject-note/);
});

test("项目会话额外参考资料 UX 优化：输入区芯片、卡片瘦身、弹窗语义修复与一键移除", async () => {
    const node = (extra = {}) => ({
        textContent: "", value: "", hidden: false, disabled: false, title: "", dataset: {}, children: [], listeners: {},
        attrs: {}, classList: {toggle() {}, add() {}, remove() {}},
        setAttribute(k, v) { this.attrs[k] = String(v); },
        addEventListener(type, fn) { this.listeners[type] = fn; },
        append(...items) { this.children.push(...items); },
        replaceChildren(...items) { this.children = [...items]; },
        focus() {}, showModal() { this.open = true; }, close() { this.open = false; this.listeners.close?.(); },
        ...extra
    });
    const elements = {
        v3OrdinaryWorkspaceContext: node(),
        chatWorkspaceSummary: node(),
        chatWorkspaceStatus: node(),
        chatWorkspaceChoose: node(),
        chatWorkspaceImport: node({hidden: true}),
        chatWorkspaceClear: node({hidden: true}),
        chatWorkspaceReload: node(),
        chatWorkspaceNew: node({hidden: true}),
        v3WorkspaceLockBadge: node({hidden: true}),
        v3WorkspaceMeta: node({hidden: true}),
        v3WorkspaceSource: node(),
        v3WorkspaceBindingState: node(),
        v3WorkspaceBudgetRow: node({hidden: true}),
        v3WorkspaceBudget: node(),
        v3WorkspaceHint: node(),
        v3ExtraReferenceBar: node({hidden: true}),
        v3ExtraReferenceChip: node(),
        chatWorkspaceDialog: node(),
        chatWorkspaceHeading: node(),
        chatWorkspaceSubtitle: node(),
        chatWorkspaceSearch: node(),
        chatWorkspaceOptions: node(),
        chatWorkspaceDialogStatus: node(),
        chatWorkspaceClose: node(),
        chatWorkspaceCancel: node(),
        chatWorkspaceServer: node(),
        chatWorkspaceComputer: node(),
        chatWorkspaceForm: node(),
        chatWorkspaceSave: node(),
        chatNativeChoose: node(),
        chatNativeCheck: node(),
        chatNativeComplete: node(),
        chatNativeRevoke: node(),
        chatNativeCandidates: node(),
        chatLocalClientDevice: node({value: ""}),
        chatFormStatus: node(),
        chatSendBtn: node(),
        chatInput: node(),
        chatStopBtn: node({hidden: true}),
        chatLiveStatus: node(),
        chatAgentSelect: node({value: "agent-1"})
    };
    const project = {id: "p1", name: "aidemotest", source: "local", state: "ACTIVE"};
    const state = {
        chatBusy: false, chatLoading: false, activeChatRun: null, chatProject: project, chatSource: null,
        selectedAgentId: "agent-1", selectedConversationId: "",
        pendingApprovals: new Map(), approvalSubmissions: new Set(), approvalHistory: [],
        approvalFeedback: new Map(), chatCancelPending: false
    };
    let currentChoice = {
        agent: "agent-1", conversation: "", loading: false, error: "",
        catalog: {enabled: true, readOnly: true, items: [{id: "ws-1", name: "产品只读参考", directory: "product-reference", available: true}], maxFiles: 4, maxTotalBytes: 32768},
        view: {selection: {mode: "NONE", workspaceId: null}, displayName: "不使用额外参考资料", directory: "", version: 0, editable: true, available: true}
    };
    const openedReference = [];
    const savedSelections = [];
    const context = {
        $: (id) => elements[id] || null,
        document: {
            body: {dataset: {}},
            createElement: (tag) => node({tagName: tag.toUpperCase()})
        },
        window: {
            CmAgentV3ConversationNavigation: {headersFor: () => ({"X-CM-Agent-Local-Project": "1"})},
            CmAgentV3Chat: {
                setWorkspaceFiles() {},
                openReferenceFiles: (focus) => openedReference.push(focus)
            }
        },
        state,
        sessionEpoch: {capture: () => 1, isCurrent: () => true},
        workspaceChoice: {
            value: () => currentChoice,
            ready: () => true,
            async save(selection) {
                savedSelections.push({...selection});
                currentChoice = {
                    ...currentChoice,
                    view: {
                        ...currentChoice.view,
                        selection,
                        displayName: selection.mode === "NONE" ? "不使用额外参考资料" : "产品只读参考",
                        directory: selection.mode === "NONE" ? "" : "product-reference"
                    }
                };
                context.renderWorkspaceChoice();
                return true;
            },
            load: async () => {}
        },
        nativeWorkspaceImport: {activate() {}, discard() {}, pick() {}, refresh() {}},
        nativeWorkspaceSource: "server",
        readyNativeImport: null,
        unknownNativeBinding: null,
        renderNativeWorkspaceImport() {},
        chatUx: {isUnknown: () => false, enabled: () => false},
        unifiedChat: () => true,
        chatWorkspaceAgent: () => currentChoice.agent,
        api: {request: () => {}},
        setStatus: (el, msg, tone) => { if (el) { el.textContent = msg; el.dataset.tone = tone; } },
        shortIdentifier: (id) => id
    };
    vm.runInNewContext([
        extractFunction(appSource, "element"),
        extractFunction(appSource, "chatUsesWorkspace"),
        extractFunction(appSource, "formatWorkspaceBytes"),
        extractFunction(appSource, "syncWorkspaceFilesPreview"),
        extractFunction(appSource, "renderExtraReferenceBar"),
        extractFunction(appSource, "clearWorkspaceSelection"),
        extractFunction(appSource, "renderWorkspaceChoice"),
        extractFunction(appSource, "updateChatSendAvailability"),
        extractFunction(appSource, "bindWorkspaceChoice"),
        "this.renderWorkspaceChoice = renderWorkspaceChoice;",
        "this.bindWorkspaceChoice = bindWorkspaceChoice;",
        "this.clearWorkspaceSelection = clearWorkspaceSelection;"
    ].join("\n"), context);
    context.bindWorkspaceChoice();

    // 1. 项目草稿态 NONE：紧凑无重复、隐藏元数据与底注、提供直达「从电脑导入」、输入区芯片隐藏。
    context.renderWorkspaceChoice();
    assert.equal(elements.chatWorkspaceSummary.textContent, "未附加项目外参考资料");
    assert.equal(elements.v3WorkspaceLockBadge.textContent, "可选");
    assert.equal(elements.v3WorkspaceLockBadge.dataset.tone, "neutral");
    assert.equal(elements.v3WorkspaceMeta.hidden, true);
    assert.equal(elements.v3WorkspaceHint.hidden, true);
    assert.equal(elements.chatWorkspaceImport.hidden, false);
    assert.equal(elements.chatWorkspaceClear.hidden, true);
    assert.equal(elements.v3ExtraReferenceBar.hidden, true);

    // 2. 打开弹窗：项目会话标题切换为「选择项目外参考资料」，哨兵项不再拼接「· 只读」。
    elements.chatWorkspaceChoose.listeners.click();
    assert.equal(elements.chatWorkspaceHeading.textContent, "选择项目外参考资料");
    assert.match(elements.chatWorkspaceSubtitle.textContent, /不会修改或覆盖当前项目目录/);
    const optionTexts = elements.chatWorkspaceOptions.children
        .filter(item => item.tagName === "LABEL")
        .map(label => label.children[1].children.map(n => n.textContent).join("|"));
    assert.equal(optionTexts[0], "不使用额外参考资料|仅使用当前项目目录，不叠加项目外参考资料");
    assert.equal(optionTexts[1], "产品只读参考|product-reference · 只读");

    // 3. 项目草稿态 SELECTED：输入区芯片立即出现并支持点击查看与一键移除。
    currentChoice = {
        ...currentChoice,
        view: {selection: {mode: "SELECTED", workspaceId: "ws-1"}, displayName: "产品只读参考", directory: "product-reference", version: 0, editable: true, available: true}
    };
    context.renderWorkspaceChoice();
    assert.equal(elements.v3OrdinaryWorkspaceContext.dataset.workspaceName, "产品只读参考");
    assert.equal(elements.chatWorkspaceSummary.textContent, "产品只读参考");
    assert.equal(elements.v3WorkspaceMeta.hidden, false);
    assert.equal(elements.chatWorkspaceClear.hidden, false);
    assert.equal(elements.v3ExtraReferenceBar.hidden, false);
    const chip = elements.v3ExtraReferenceChip.children[0];
    assert.equal(chip.dataset.tone, "editable");
    chip.children[0].listeners.click();
    assert.deepEqual(openedReference, [true]);

    // 配对设备模式下芯片切换为暂停态。
    elements.chatLocalClientDevice.value = "dev-1";
    context.renderWorkspaceChoice();
    assert.equal(elements.v3OrdinaryWorkspaceContext.dataset.workspacePaused, "true");
    assert.equal(elements.v3ExtraReferenceChip.children[0].dataset.tone, "paused");

    // 取消设备后点击芯片「×」一键移除。
    elements.chatLocalClientDevice.value = "";
    context.renderWorkspaceChoice();
    elements.v3ExtraReferenceChip.children[0].children[1].listeners.click();
    await new Promise(resolve => setTimeout(resolve, 10));
    assert.deepEqual(savedSelections, [{mode: "NONE", workspaceId: null}]);
    assert.equal(elements.v3ExtraReferenceBar.hidden, true);

    // 4. 锁定态 NONE 使用中性徽章，不再误用琥珀色锁定警告。
    currentChoice = {
        ...currentChoice,
        conversation: "conv-1",
        view: {selection: {mode: "NONE", workspaceId: null}, displayName: "不使用额外参考资料", directory: "", version: 1, editable: false, available: true}
    };
    context.renderWorkspaceChoice();
    assert.equal(elements.v3WorkspaceLockBadge.textContent, "已固定");
    assert.equal(elements.v3WorkspaceLockBadge.dataset.tone, "neutral");
    assert.equal(elements.v3WorkspaceMeta.hidden, true);
    assert.equal(elements.v3ExtraReferenceBar.hidden, true);

    // 5. 锁定态 SELECTED 在输入区显示带锁态芯片且不提供移除按钮。
    currentChoice = {
        ...currentChoice,
        view: {selection: {mode: "SELECTED", workspaceId: "ws-1"}, displayName: "产品只读参考", directory: "product-reference", version: 1, editable: false, available: true}
    };
    context.renderWorkspaceChoice();
    assert.equal(elements.v3WorkspaceLockBadge.dataset.tone, "locked");
    assert.equal(elements.v3ExtraReferenceBar.hidden, false);
    const lockedChip = elements.v3ExtraReferenceChip.children[0];
    assert.equal(lockedChip.dataset.tone, "locked");
    assert.equal(lockedChip.children.length, 1, "锁定态芯片不应提供移除按钮");

    // 6. P2-2：已有消息项目会话在 NONE 且 deferredBindOnly=true 时开放一次中途补绑，弹窗隐藏 NONE 并阻止空提交，补绑后立刻锁定。
    savedSelections.length = 0;
    state.selectedConversationId = "conv-deferred";
    state.chatSource = {id: "conv-deferred", agentId: "agent-1"};
    currentChoice = {
        ...currentChoice,
        conversation: "conv-deferred",
        view: {selection: {mode: "NONE", workspaceId: null}, displayName: "不使用额外参考资料", directory: "", version: 0, editable: true, available: true, deferredBindOnly: true}
    };
    context.renderWorkspaceChoice();
    assert.equal(elements.v3WorkspaceLockBadge.textContent, "可补绑一次");
    assert.equal(elements.v3WorkspaceLockBadge.dataset.tone, "editable");
    assert.equal(elements.v3OrdinaryWorkspaceContext.dataset.workspaceDeferred, "true");
    assert.equal(elements.chatWorkspaceChoose.textContent, "补绑登记目录");
    assert.equal(elements.chatWorkspaceImport.textContent, "从电脑补绑导入");
    assert.equal(elements.chatWorkspaceImport.hidden, false);

    // 存在活动 Run 时即时收紧补绑入口，避免运行中途误触发补绑。
    state.activeChatRun = {id: "run-1", status: "RUNNING"};
    context.renderWorkspaceChoice();
    assert.equal(elements.chatWorkspaceChoose.disabled, true);
    assert.equal(elements.chatWorkspaceImport.hidden, true);
    assert.equal(elements.v3WorkspaceLockBadge.textContent, "运行中暂锁");

    // 运行结束后恢复可补绑：打开弹窗应显示补绑标题、省略 NONE 哨兵项并在未选目录时阻止提交。
    state.activeChatRun = null;
    context.renderWorkspaceChoice();
    elements.chatWorkspaceChoose.listeners.click();
    assert.equal(elements.chatWorkspaceHeading.textContent, "首次补充绑定项目外参考资料");
    assert.match(elements.chatWorkspaceSubtitle.textContent, /立即随会话固定/);
    const optionRadios = elements.chatWorkspaceOptions.children
        .filter(child => child.tagName === "LABEL")
        .map(label => label.children[0]);
    assert.deepEqual(optionRadios.map(radio => radio.value), ["ws-1"], "延迟补绑弹窗不应提供无意义的 NONE 选项");
    await elements.chatWorkspaceForm.listeners.submit({preventDefault() {}});
    assert.equal(savedSelections.length, 0, "未选择登记目录时不应提交补绑请求");
    assert.match(elements.chatWorkspaceDialogStatus.textContent, /请先选择一个可用的登记目录/);

    // 选中目录并提交补绑：保存成功并提示后续轮次自动只读注入。
    optionRadios[0].checked = true;
    optionRadios[0].listeners.change();
    await elements.chatWorkspaceForm.listeners.submit({preventDefault() {}});
    assert.deepEqual(savedSelections, [{mode: "SELECTED", workspaceId: "ws-1"}]);
    assert.match(elements.chatFormStatus.textContent, /首次补绑/);
});

test("第三期：项目文件引用芯片栏去重/上限校验、requestPayload 与项目工作区默认 NONE 契约", async () => {
    const nav = require("../../main/resources/META-INF/resources/console/v3/assets/chat-navigation.js");
    // 1. requestPayload 仅在项目会话且未选配对设备时携带去重后的 referencedPaths。
    const project = {id: "p1", source: "local", state: "ACTIVE"};
    assert.deepEqual(nav.requestPayload("请核对配置", null, project, "ASK_ON_RISK", ["docs/a.md", "docs/a.md", "src/App.java"]), {
        input: "请核对配置",
        localClient: null,
        useSelectedAgent: true,
        projectAuthorizationMode: "ASK_ON_RISK",
        referencedPaths: ["docs/a.md", "src/App.java"]
    });
    assert.equal("referencedPaths" in nav.requestPayload("普通消息", null, null, "ASK_ON_RISK", ["docs/a.md"]), false);
    assert.equal("referencedPaths" in nav.requestPayload("设备消息", {deviceId: "d1"}, project, "ASK_ON_RISK", ["docs/a.md"]), false);

    // 2. createWorkspaceSelectionState 在项目会话下支持 getDefaultSelection=NONE 与 getHeaders 透传。
    const requests = [];
    const ws = core.createWorkspaceSelectionState({
        api: {
            request: async (url, options) => {
                requests.push({url, options});
                if (url.endsWith("/workspaces")) return {enabled: true, readOnly: true, items: [{id: "ws-1", name: "规范", directory: "spec", available: true}], maxFiles: 4, maxTotalBytes: 32768};
                return {selection: {mode: "SELECTED", workspaceId: "ws-1"}, displayName: "规范", directory: "spec", version: 1, editable: true, available: true};
            }
        },
        getEpoch: () => 1,
        getHeaders: () => ({"X-CM-Agent-Local-Project": "1"}),
        getDefaultSelection: () => ({mode: "NONE", workspaceId: null, displayName: "不使用额外参考资料"})
    });
    await ws.load("agent-1", "");
    assert.equal(ws.value().view.selection.mode, "NONE");
    assert.equal(ws.value().view.displayName, "不使用额外参考资料");
    await ws.load("agent-1", "conv-1");
    assert.deepEqual(requests.at(-1).options.headers, {"X-CM-Agent-Local-Project": "1"});
    await ws.save({mode: "NONE", workspaceId: null});
    assert.deepEqual(requests.at(-1).options.headers, {"X-CM-Agent-Local-Project": "1"});

    // 3. app.js 引用芯片栏：校验上限 8、去重、非法遍历拒绝及普通/配对设备拒绝。
    const bar = {hidden: true};
    const list = {children: [], replaceChildren(...n) { this.children = [...n]; }, append(...n) { this.children.push(...n); }};
    const formStatus = {textContent: "", dataset: {}};
    const deviceSelect = {value: ""};
    const state = {chatProject: project, referencedProjectPaths: []};
    const ctx = {
        $: (id) => ({v3ReferencedFilesBar: bar, v3ReferencedFilesList: list, chatFormStatus: formStatus, chatLocalClientDevice: deviceSelect})[id] || null,
        state,
        unifiedChat: () => true,
        element: (tag, opts = {}) => ({
            tag, ...opts, children: [], attrs: {},
            setAttribute(k, v) { this.attrs[k] = v; },
            addEventListener() {},
            append(...n) { this.children.push(...n); }
        }),
        setStatus: (el, msg, tone) => { if (el) { el.textContent = msg; el.dataset.tone = tone; } }
    };
    vm.runInNewContext([
        "const MAX_REFERENCED_PROJECT_PATHS = 8;",
        extractFunction(appSource, "normalizeReferencedProjectPath"),
        extractFunction(appSource, "renderReferencedProjectPaths"),
        extractFunction(appSource, "addReferencedProjectPath"),
        extractFunction(appSource, "removeReferencedProjectPath"),
        extractFunction(appSource, "clearReferencedProjectPaths"),
        "this.addReferencedProjectPath = addReferencedProjectPath;",
        "this.removeReferencedProjectPath = removeReferencedProjectPath;",
        "this.clearReferencedProjectPaths = clearReferencedProjectPaths;"
    ].join("\n"), ctx);

    assert.equal(ctx.addReferencedProjectPath("../secret.txt").ok, false);
    assert.equal(ctx.addReferencedProjectPath("docs/README.md").added, true);
    assert.equal(ctx.addReferencedProjectPath("docs/README.md").duplicate, true);
    assert.equal(state.referencedProjectPaths.length, 1);
    assert.equal(bar.hidden, false);
    for (let i = 2; i <= 8; i++) assert.equal(ctx.addReferencedProjectPath(`src/f${i}.java`).added, true);
    assert.equal(ctx.addReferencedProjectPath("src/f9.java").ok, false, "超过 8 个应拒绝");
    ctx.removeReferencedProjectPath("docs/README.md");
    assert.equal(state.referencedProjectPaths.length, 7);
    ctx.clearReferencedProjectPaths();
    assert.equal(state.referencedProjectPaths.length, 0);
    assert.equal(bar.hidden, true);
});

test("工具页固定项目工具目录支持能力静默隐藏、成功刷新工具列表与网络未知防重锁", async () => {
    const section = {hidden: false};
    const button = {disabled: false, textContent: "登记固定项目工具目录"};
    const status = {textContent: "", dataset: {}};
    const state = {projectToolsInstalling: false, projectToolsInstallUnknown: false};
    let currentEpoch = 1;
    let mode = "forbidden";
    let toolsReloaded = 0;
    const requests = [];
    const ctx = {
        $: (id) => ({
            projectToolCatalogSection: section,
            installProjectToolsBtn: button,
            projectToolCatalogStatus: status
        })[id] || null,
        state,
        sessionEpoch: {
            capture: () => currentEpoch,
            isCurrent: (value) => value === currentEpoch
        },
        setStatus: (el, text, tone) => {
            el.textContent = text;
            el.dataset.tone = tone;
        },
        loadTools: async () => { toolsReloaded += 1; },
        api: {
            request: async (url, options) => {
                requests.push({url, options});
                if (url === "/api/projects/capabilities") {
                    if (mode === "forbidden") {
                        const err = new Error("无权限");
                        err.status = 403;
                        throw err;
                    }
                    if (mode === "disabled") return {enabled: false, conversations: false};
                    return {enabled: true, conversations: true};
                }
                if (url === "/api/projects/tools") {
                    if (mode === "fail403") {
                        const err = new Error("缺少 tool:write 权限");
                        err.status = 403;
                        throw err;
                    }
                    if (mode === "fail504") {
                        const err = new Error("上游超时");
                        err.status = 504;
                        throw err;
                    }
                    return {registered: 6};
                }
                throw new Error(`unexpected ${url}`);
            }
        }
    };
    vm.runInNewContext([
        extractFunction(appSource, "loadProjectToolCatalog"),
        extractFunction(appSource, "installProjectToolCatalog"),
        "this.loadProjectToolCatalog = loadProjectToolCatalog;",
        "this.installProjectToolCatalog = installProjectToolCatalog;"
    ].join("\n"), ctx);

    // 1. 403 或未开放本机项目能力时静默隐藏该区域。
    assert.equal(await ctx.loadProjectToolCatalog(), false);
    assert.equal(section.hidden, true);
    mode = "disabled";
    assert.equal(await ctx.loadProjectToolCatalog(), false);
    assert.equal(section.hidden, true);

    // 2. 能力开放后显示按钮；4xx 失败允许重试。
    mode = "fail403";
    assert.equal(await ctx.loadProjectToolCatalog(), true);
    assert.equal(section.hidden, false);
    await ctx.installProjectToolCatalog();
    assert.equal(button.disabled, false);
    assert.equal(state.projectToolsInstallUnknown, false);
    assert.match(status.textContent, /缺少 tool:write 权限/);

    // 3. 成功登记后更新文案并自动刷新工具列表。
    mode = "ok";
    await ctx.installProjectToolCatalog();
    assert.equal(button.textContent, "固定项目工具目录已登记");
    assert.equal(toolsReloaded, 1);
    assert.equal(status.dataset.tone, "success");

    // 4. 网络/5xx 未知失败后锁定按钮，避免重复提交登记。
    mode = "fail504";
    button.disabled = false;
    await ctx.installProjectToolCatalog();
    assert.equal(state.projectToolsInstallUnknown, true);
    assert.equal(button.disabled, true);
    assert.match(status.textContent, /登记结果尚未确认/);
    const requestCountBeforeReplay = requests.length;
    await ctx.installProjectToolCatalog();
    assert.equal(requests.length, requestCountBeforeReplay, "锁定状态下不应重复发起 POST");
});
