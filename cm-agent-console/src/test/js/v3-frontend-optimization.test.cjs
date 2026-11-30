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
    const match = source.match(new RegExp(`(?:async )?function ${name}\\([^)]*\\) \\{[\\s\\S]*?\\n    \\}`));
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
    assert.equal(fetched.at(-1), "/console/v3/projects.html");
    assert.equal(pushed.at(-1), "/console/v3/projects.html?projectId=p-42");
});

test("V3 静态壳层已完成样式瘦身、脚本 defer、顶栏统一与视觉缺陷修复", () => {
    const allPages = ["login", "overview", "agents", "model-configs", "tools", "skills", "projects", "local-client", "chat", "runs", "audit"];
    const nonChatPages = ["overview", "agents", "model-configs", "tools", "skills", "projects", "local-client", "runs", "audit"];
    for (const page of allPages) {
        const html = fs.readFileSync(path.join(v3Dir, `${page}.html`), "utf8");
        assert.doesNotMatch(html, /\/console\/v2\/assets\/[^"]+\.css/, `${page}.html 不应再引入冗余 V2 CSS`);
        const deferScripts = Array.from(html.matchAll(/<script\s+src="([^"]+)"\s+defer><\/script>/g), (m) => m[1]);
        assert.equal(deferScripts.length, 14, `${page}.html 的 14 个预载脚本均应使用 defer`);
    }
    for (const page of nonChatPages) {
        const html = fs.readFileSync(path.join(v3Dir, `${page}.html`), "utf8");
        assert.doesNotMatch(html, /id="v3ContextToggle"|id="v3ContextPanel"|class="user-avatar"/, `${page}.html 不应保留聊天专属上下文控件或静态头像`);
    }
    const localClientHtml = fs.readFileSync(path.join(v3Dir, "local-client.html"), "utf8");
    assert.doesNotMatch(localClientHtml, /控制台服务已连接|class="online-dot"/);
    const projectsHtml = fs.readFileSync(path.join(v3Dir, "projects.html"), "utf8");
    assert.match(projectsHtml, /当前工作区 <span aria-hidden="true">\/<\/span> <b>项目管理<\/b>/);
    assert.match(projectsHtml, />操作前询问<\/option>/);
    assert.match(projectsHtml, />高风险时询问<\/option>/);
    assert.match(projectsHtml, />完全访问<\/option>/);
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
    const allPages = ["login", "overview", "agents", "model-configs", "tools", "skills", "projects", "local-client", "chat", "runs", "audit"];
    for (const page of allPages) {
        const html = fs.readFileSync(path.join(v3Dir, `${page}.html`), "utf8");
        assert.match(html, /compatibility\.css\?v=3\.2\.0/, `${page}.html 应引用 compatibility.css?v=3.2.0`);
        assert.match(html, /workspace\.css\?v=3\.7\.2/, `${page}.html 应引用 workspace.css?v=3.7.2`);
        assert.match(html, /chat-workspace\.css\?v=3\.10\.0/, `${page}.html 应引用 chat-workspace.css?v=3.10.0`);
        assert.match(html, /project-file-preview\.css\?v=3\.6\.1/, `${page}.html 应引用 project-file-preview.css?v=3.6.1`);
        assert.match(html, /console-core\.js\?v=2\.0\.23/, `${page}.html 应引用 console-core.js?v=2.0.23`);
        assert.match(html, /chat-navigation\.js\?v=3\.5\.2/, `${page}.html 应引用 chat-navigation.js?v=3.5.2`);
        assert.match(html, /app\.js\?v=2\.0\.54/, `${page}.html 应引用 app.js?v=2.0.54`);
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
