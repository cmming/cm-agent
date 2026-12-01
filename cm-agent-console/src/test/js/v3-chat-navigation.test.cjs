const test = require("node:test");
const assert = require("node:assert/strict");
const navigation = require("../../main/resources/META-INF/resources/console/v3/assets/chat-navigation.js");
const core = require("../../main/resources/META-INF/resources/assets/console-core.js");

test("会话相对时间按当地日期显示，跨日仍准确标记昨天", () => {
    const now = new Date(2026, 10, 23, 0, 10);
    assert.equal(navigation.threadAge(new Date(2026, 10, 22, 23, 45).toISOString(), now), "昨天");
    assert.equal(navigation.threadAge(new Date(2026, 10, 23, 0, 10).toISOString(), now), "刚刚");
    assert.equal(navigation.threadAge("无效时间", now), "");
});

test("项目和独立会话在同级按活动排序，关键词也可命中已经加载的项目会话", () => {
    const ordinary = {id: "ordinary", title: "整理周报", updatedAt: "2026-11-23T01:00:00Z"};
    const home = {id: "home", source: "local", name: "工作目录", updatedAt: "2026-11-23T03:00:00Z", matchedChild: true};
    const device = {id: "device", source: "client", name: "归档资料", updatedAt: "2026-11-23T02:00:00Z"};
    const rows = navigation.rootEntries([ordinary], [device, home]);
    assert.deepEqual(rows.map(row => row.project?.id || row.thread.id), ["home", "device", "ordinary"]);
    assert.deepEqual(navigation.rootEntries([ordinary], [device], "周报").map(row => row.thread.id), ["ordinary"]);
    assert.equal(navigation.rootEntries([ordinary], [home], "项目内会话")[0].project.id, "home");
});

test("同一项目选择另一台设备时只发送单轮设备授权，选择项目执行时才带项目操作方式", () => {
    const local = {id: "project", source: "local"};
    const device = {deviceId: "paired", mode: "ASK_ON_EFFECT", categories: ["COMMAND"]};
    assert.deepEqual(navigation.requestPayload("请整理", null, local, "ASK_ON_RISK"), {
        input: "请整理", localClient: null, useSelectedAgent: true, projectAuthorizationMode: "ASK_ON_RISK"
    });
    assert.deepEqual(navigation.requestPayload("请整理", device, local, "FULL_ACCESS"), {
        input: "请整理", localClient: device, useSelectedAgent: true
    });
    assert.deepEqual(navigation.headersFor(local), {"X-CM-Agent-Local-Project": "1"});
    assert.deepEqual(navigation.headersFor({id: "c", source: "client"}), {"X-CM-Agent-Client-Project": "1"});
    assert.throws(() => navigation.requestPayload("请整理", device, {source: "client"}, "FULL_ACCESS"), /已绑定/);
    assert.equal(navigation.conversationBase("a/b"), "/api/conversations/a%2Fb");
});

test("统一视图保留原会话不同 Agent 的已处理审批，仍排除其他会话和待处理项", () => {
    const first = {approvalId: "a", conversationId: "chat", runId: "r1", agentId: "A",
        status: "APPROVED", decidedAt: "2026-11-23T01:00:00Z", canDecide: true};
    const next = {...first, approvalId: "b", runId: "r2", agentId: "B", decidedAt: "2026-11-23T02:00:00Z"};
    const pending = {...first, approvalId: "p", status: "PENDING"};
    const other = {...first, approvalId: "c", conversationId: "other"};
    const rows = core.mergeApprovalHistory([first], [next, pending, other], "B", "chat", true);
    assert.deepEqual(rows.map(row => row.approvalId), ["b", "a"]);
    assert.ok(rows.every(row => row.canDecide === false));
    assert.deepEqual(core.mergeApprovalHistory([first], [next], "B", "chat").map(row => row.approvalId), ["b"]);
});

function serverSearchHarness(request) {
    let nextTimer = 0;
    const pendingTimers = new Map();
    const calls = [];
    const changes = [];
    const search = navigation.createServerConversationSearch({
        host: {
            setTimeout(callback) {
                const key = ++nextTimer;
                pendingTimers.set(key, callback);
                return key;
            },
            clearTimeout(key) { pendingTimers.delete(key); }
        },
        request(path) {
            const query = new URL(path, "http://example.test").searchParams.get("q");
            calls.push(query);
            return request(query);
        },
        changed() { changes.push(search.value()); }
    });
    return {search, calls, changes, flush() {
        const timers = [...pendingTimers.values()];
        pendingTimers.clear();
        return Promise.all(timers.map(callback => callback()));
    }};
}

test("普通会话搜索区分加载、失败和空结果，重试保留关键词与同号脱敏诊断", async () => {
    let attempts = 0;
    const h = serverSearchHarness(async () => {
        if (++attempts === 1) {
            throw Object.assign(new Error("https://private.example.test secret=fixture-only"), {
                status: 503, code: "SEARCH_UNAVAILABLE", errorId: "fixture-error-42"
            });
        }
        return {items: []};
    });
    h.search.search("  中文标题  ");
    assert.deepEqual(h.calls, []);
    assert.equal(h.search.value().status, "loading");
    await h.flush();
    assert.deepEqual(h.search.value(), {
        query: "中文标题", status: "failed", items: [],
        failure: "普通会话搜索失败。 错误码 SEARCH_UNAVAILABLE 错误编号 fixture-error-42"
    });
    await h.search.search(h.search.value().query, {retry: true});
    assert.deepEqual(h.calls, ["中文标题", "中文标题"]);
    assert.deepEqual(h.changes.map(state => state.status), ["loading", "failed", "loading", "loaded"]);
    assert.deepEqual(h.search.value(), {query: "中文标题", status: "loaded", items: [], failure: ""});
});

test("切换关键词或关闭弹框后，迟到响应和未触发的防抖搜索失效", async () => {
    let finishFirst;
    const last = {id: "current", title: "当前关键词命中"};
    const h = serverSearchHarness(query => query === "旧关键词"
        ? new Promise(resolve => { finishFirst = resolve; }) : Promise.resolve({items: [last]}));
    h.search.search("旧关键词");
    const first = h.flush();
    h.search.search("当前关键词");
    await h.flush();
    finishFirst({items: [{id: "stale", title: "旧结果"}]});
    await first;
    assert.deepEqual(h.search.value().items, [last]);
    h.search.search("即将关闭");
    h.search.reset();
    await h.flush();
    assert.deepEqual(h.calls, ["旧关键词", "当前关键词"]);
    assert.equal(h.search.value().status, "idle");
});

test("普通会话搜索拒绝原始响应及不符合格式的诊断字段", async () => {
    const h = serverSearchHarness(async () => {
        throw Object.assign(new Error("java.lang.IllegalStateException: /internal/path"), {
            status: 403, code: "https://private.example.test/raw", errorId: "Bearer fixture-secret"
        });
    });
    h.search.search("权限检查");
    await h.flush();
    assert.equal(h.search.value().failure, "当前账号无权搜索普通会话。");
});

function createNavDomHarness() {
    const byId = new Map();
    const registerTree = (node) => {
        if (!node || typeof node !== "object") return;
        if (node.id) byId.set(node.id, node);
        for (const child of node.children || []) registerTree(child);
    };
    const parseAttrs = (attrText) => {
        const attrs = new Map();
        for (const match of attrText.matchAll(/([a-zA-Z0-9_-]+)(?:="([^"]*)")?/g)) {
            attrs.set(match[1], match[2] ?? "");
        }
        return attrs;
    };
    class FakeNode {
        constructor(tag = "div") {
            this.tagName = tag.toUpperCase();
            this.id = "";
            this.className = "";
            this.textContent = "";
            this.value = "";
            this.checked = false;
            this.disabled = false;
            this.hidden = false;
            this.open = false;
            this.title = "";
            this.dataset = {};
            this.children = [];
            this.attributes = new Map();
            this.listeners = new Map();
            this.classList = {
                add: (...names) => {
                    const set = new Set(this.className.split(/\s+/).filter(Boolean));
                    names.forEach(n => set.add(n));
                    this.className = [...set].join(" ");
                },
                remove: (...names) => {
                    const set = new Set(this.className.split(/\s+/).filter(Boolean));
                    names.forEach(n => set.delete(n));
                    this.className = [...set].join(" ");
                },
                contains: (name) => this.className.split(/\s+/).includes(name),
                toggle: (name, force) => {
                    const has = this.classList.contains(name);
                    const next = force === undefined ? !has : Boolean(force);
                    if (next) this.classList.add(name); else this.classList.remove(name);
                    return next;
                }
            };
        }
        setAttribute(k, v) {
            this.attributes.set(k, String(v));
            if (k === "id") { this.id = String(v); byId.set(this.id, this); }
            if (k === "hidden") this.hidden = true;
            if (k === "class") this.className = String(v);
        }
        getAttribute(k) { return this.attributes.has(k) ? this.attributes.get(k) : null; }
        removeAttribute(k) { this.attributes.delete(k); if (k === "hidden") this.hidden = false; }
        append(...nodes) {
            for (const n of nodes) {
                if (typeof n === "string") this.textContent += n;
                else if (n) { this.children.push(n); registerTree(n); }
            }
        }
        replaceChildren(...nodes) {
            this.children = [];
            this.append(...nodes);
        }
        addEventListener(type, fn) {
            const list = this.listeners.get(type) || [];
            list.push(fn);
            this.listeners.set(type, list);
        }
        removeEventListener(type, fn) {
            const list = this.listeners.get(type) || [];
            this.listeners.set(type, list.filter(item => item !== fn));
        }
        dispatchEvent(event) {
            const evt = {preventDefault() {}, stopPropagation() {}, currentTarget: this, target: this, ...event};
            for (const fn of [...(this.listeners.get(evt.type) || [])]) fn(evt);
        }
        click() { this.dispatchEvent({type: "click", button: 0}); }
        focus() {}
        select() {}
        showModal() { this.open = true; }
        close() {
            if (!this.open) return;
            this.open = false;
            this.dispatchEvent({type: "close"});
        }
        closest() { return null; }
        querySelector(selector) { return this.querySelectorAll(selector)[0] || null; }
        querySelectorAll(selector) {
            const out = [];
            const match = (node) => {
                if (selector.startsWith("#")) return node.id === selector.slice(1);
                if (selector.startsWith(".")) return node.classList.contains(selector.slice(1));
                return false;
            };
            const walk = (node) => {
                for (const child of node.children || []) {
                    if (match(child)) out.push(child);
                    walk(child);
                }
            };
            walk(this);
            return out;
        }
        insertAdjacentHTML(_pos, html) {
            // 解析对话模板中的带 id 标签，足以驱动弹窗交互单测。
            for (const m of html.matchAll(/<([a-z0-9-]+)([^>]*)>/gi)) {
                const tag = m[1].toLowerCase();
                const attrs = parseAttrs(m[2]);
                if (!attrs.has("id")) continue;
                const el = new FakeNode(tag);
                for (const [k, v] of attrs.entries()) el.setAttribute(k, v);
                if (attrs.has("disabled")) el.disabled = true;
                this.append(el);
            }
        }
        set innerHTML(html) {
            this.children = [];
            this.insertAdjacentHTML("beforeend", String(html || ""));
        }
    }

    const container = new FakeNode("div");
    container.id = "v3UnifiedConversationNavigation";
    const list = new FakeNode("div"); list.id = "chatConversationList";
    const projectList = new FakeNode("div"); projectList.id = "v3SidebarProjects";
    const newConv = new FakeNode("button"); newConv.id = "v3NewConversation";
    const findConv = new FakeNode("button"); findConv.id = "v3FindConversation";
    const newLocalProject = new FakeNode("button"); newLocalProject.id = "v3NewLocalProject"; newLocalProject.hidden = true;
    const dialogs = new FakeNode("div"); dialogs.id = "v3SidebarDialogs";
    const body = new FakeNode("body");
    body.append(container, list, projectList, newConv, findConv, newLocalProject, dialogs);

    const document = {
        body,
        activeElement: null,
        getElementById: (id) => byId.get(id) || null,
        createElement: (tag) => new FakeNode(tag),
        createElementNS: (_ns, tag) => new FakeNode(tag),
        addEventListener() {},
        removeEventListener() {},
        querySelectorAll: () => []
    };
    const host = {
        setTimeout,
        clearTimeout,
        crypto: {randomUUID: () => "00000000-0000-4000-8000-000000000099"},
        sessionStorage: {getItem: () => null, setItem() {}, removeItem() {}},
        CmAgentV3ProjectModelConfiguration: {
            create({container: mount}) {
                const marker = new FakeNode("div");
                marker.textContent = "MODEL_PANEL_MOUNTED";
                mount.append(marker);
                return {load: async () => {}, dispose() { mount.replaceChildren(); }};
            }
        }
    };
    return {document, host, container, byId};
}

test("侧栏支持归档项目折叠切换、项目设置重命名、显式归档与网络未知防重锁", async () => {
    const h = createNavDomHarness();
    let localProjects = [
        {id: "p-active", name: "活跃项目", state: "ACTIVE", version: 2, updatedAt: "2026-12-01T08:00:00Z"},
        {id: "p-archived", name: "旧归档项目", state: "ARCHIVED", version: 5, updatedAt: "2026-11-01T08:00:00Z"}
    ];
    let archiveAttempts = 0;
    const calls = [];
    const updatedEvents = [];
    const nav = navigation.create({
        document: h.document,
        host: h.host,
        isCurrent: () => true,
        storageKey: "test-nav-key",
        api: {
            request: async (path, options) => {
                calls.push({path, method: options?.method || "GET", body: options?.body ? JSON.parse(options.body) : null});
                if (path.startsWith("/api/conversations")) return {items: []};
                if (path === "/api/projects/capabilities") return {enabled: true, canRegister: true};
                if (path === "/api/client-projects/capabilities") return {enabled: false};
                if (path.startsWith("/api/projects?")) return localProjects;
                if (path === "/api/projects/p-active" && (!options || !options.method)) {
                    return localProjects[0];
                }
                if (path === "/api/projects/p-active" && options?.method === "PATCH") {
                    const body = JSON.parse(options.body);
                    assert.equal(body.expectedVersion, 2);
                    localProjects[0] = {...localProjects[0], name: body.name, version: 3};
                    return localProjects[0];
                }
                if (path === "/api/projects/p-active/archive" && options?.method === "POST") {
                    archiveAttempts += 1;
                    if (archiveAttempts === 1) {
                        const err = new Error("网络超时");
                        err.status = 504;
                        throw err;
                    }
                    localProjects[0] = {...localProjects[0], state: "ARCHIVED", version: 4};
                    return localProjects[0];
                }
                return [];
            }
        },
        onSelect: async () => {},
        onDraft: async () => {},
        onProjectUpdated: (project) => { updatedEvents.push(project); },
        onError: () => {}
    });

    await nav.mount({remember: false});
    const projectList = h.byId.get("v3SidebarProjects");
    const renderNames = () => projectList.querySelectorAll(".v3-project-row").map(node => node.title);
    assert.deepEqual(renderNames(), ["活跃项目"], "默认折叠隐藏已归档项目");
    const archivedToggle = h.byId.get("v3SidebarArchivedToggle");
    assert.ok(archivedToggle, "存在归档项目时展示折叠切换按钮");
    assert.match(archivedToggle.textContent, /显示已归档项目（1）/);

    archivedToggle.click();
    await new Promise(resolve => setTimeout(resolve, 10));
    assert.deepEqual(renderNames(), ["活跃项目", "旧归档项目"]);
    h.byId.get("v3SidebarArchivedToggle").click();
    await new Promise(resolve => setTimeout(resolve, 10));
    assert.deepEqual(renderNames(), ["活跃项目"]);

    // 打开项目设置弹窗 -> 核对最新版本 -> 挂载默认模型配置 -> 提交重命名。
    await nav.openProjectManage({id: "p-active", source: "local", name: "缓存旧名", state: "ACTIVE", version: 1});
    assert.equal(h.byId.get("v3ProjectManageDialog").open, true);
    assert.equal(h.byId.get("v3ProjectManageName").value, "活跃项目");
    assert.equal(h.byId.get("v3ProjectManageModelHost").children[0]?.textContent, "MODEL_PANEL_MOUNTED");

    h.byId.get("v3ProjectManageName").value = "重命名后项目";
    h.byId.get("v3ProjectManageRenameForm").dispatchEvent({type: "submit"});
    await new Promise(resolve => setTimeout(resolve, 15));
    assert.equal(updatedEvents.at(-1)?.name, "重命名后项目");
    assert.equal(updatedEvents.at(-1)?.version, 3);
    assert.deepEqual(renderNames(), ["重命名后项目"]);

    // 归档必须显式勾选确认；遇到 504 网络未知后进入防重锁，不再重复提交。
    assert.equal(h.byId.get("v3ProjectManageArchiveBtn").disabled, true);
    h.byId.get("v3ProjectManageArchiveConfirm").checked = true;
    h.byId.get("v3ProjectManageArchiveConfirm").dispatchEvent({type: "change"});
    assert.equal(h.byId.get("v3ProjectManageArchiveBtn").disabled, false);

    h.byId.get("v3ProjectManageArchiveBtn").click();
    await new Promise(resolve => setTimeout(resolve, 15));
    assert.equal(archiveAttempts, 1);
    assert.equal(h.byId.get("v3ProjectManageArchiveStatus").dataset.phase, "UNKNOWN");
    assert.equal(h.byId.get("v3ProjectManageArchiveBtn").disabled, true);
    assert.equal(h.byId.get("v3ProjectManageArchiveConfirm").disabled, true);

    nav.dispose();
});

test("侧栏支持配对设备项目多来源登记与发起新会话", async () => {
    const h = createNavDomHarness();
    const client = require("../../main/resources/META-INF/resources/console/v2/assets/client-projects.js");
    const localProjectsModule = require("../../main/resources/META-INF/resources/console/v2/assets/local-projects.js");
    h.host.CmAgentClientProjects = client;
    const clientProjects = [];
    const drafts = [];
    const nav = navigation.create({
        document: h.document,
        host: h.host,
        isCurrent: () => true,
        storageKey: "test-nav-key-client",
        localProjects: localProjectsModule,
        api: {
            request: async (path, options) => {
                if (path.startsWith("/api/conversations")) return {items: []};
                if (path === "/api/projects/capabilities") return {enabled: true, canRegister: true, conversations: true};
                if (path === "/api/client-projects/capabilities") return {enabled: true, conversations: true};
                if (path.startsWith("/api/projects?")) return [];
                if (path.startsWith("/api/client-projects?")) return clientProjects;
                if (path === "/api/local-client/devices") return [{deviceId: "dev-01", displayName: "办公电脑", state: "ACTIVE"}];
                if (path === "/api/client-projects/selections" && options?.method === "POST") {
                    const body = JSON.parse(options.body);
                    assert.equal(body.deviceId, "dev-01");
                    assert.equal(body.suggestedName, "远端仓库");
                    return {requestId: body.requestId, expiresAt: new Date(Date.now() + 5000).toISOString()};
                }
                if (path.startsWith("/api/client-projects/selections/")) {
                    const created = {id: "cp-1", displayName: "远端仓库", state: "ACTIVE", version: 1, deviceId: "dev-01", updatedAt: "2026-12-01T09:00:00Z"};
                    clientProjects.splice(0, clientProjects.length, created);
                    return {requestId: "00000000-0000-4000-8000-000000000099", state: "SUCCEEDED", project: created};
                }
                if (path.startsWith("/api/client-projects/cp-1/chat/conversations")) return [];
                return [];
            }
        },
        onSelect: async () => {},
        onDraft: async (project) => { drafts.push(project); },
        onError: (err) => { throw err; }
    });

    await nav.mount({remember: false});
    assert.equal(h.byId.get("v3NewLocalProject").hidden, false);
    assert.equal(h.byId.get("v3ProjectRegistrationSourceSwitch").hidden, false, "双来源同时开放时显示来源切换");

    h.byId.get("v3NewLocalProject").click();
    h.byId.get("v3ProjectSourceClient").click();
    await new Promise(resolve => setTimeout(resolve, 15));
    assert.equal(h.byId.get("v3ClientProjectDevice").value, "dev-01");
    h.byId.get("v3ClientProjectSuggestedName").value = "远端仓库";
    h.byId.get("v3ClientProjectRegistrationForm").dispatchEvent({type: "submit"});
    await new Promise(resolve => setTimeout(resolve, 25));

    assert.equal(drafts.length, 1);
    assert.equal(drafts[0].id, "cp-1");
    assert.equal(drafts[0].source, "client");
    // 展开的配对设备项目分支中存在「新建会话」按钮。
    const createBtn = h.byId.get("v3SidebarProjects").querySelectorAll(".v3-thread-add")[0];
    assert.ok(createBtn, "配对设备项目分支应提供新建会话按钮");
    createBtn.click();
    await new Promise(resolve => setTimeout(resolve, 10));
    assert.equal(drafts.length, 2);
    assert.equal(drafts[1].source, "client");
    nav.dispose();
});
