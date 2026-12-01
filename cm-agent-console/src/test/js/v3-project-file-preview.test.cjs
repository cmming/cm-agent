const test = require("node:test");
const assert = require("node:assert/strict");
const {createReader, createPanel, checkedChunk, failureText} = require("../../main/resources/META-INF/resources/console/v3/assets/project-file-preview.js");
const client = require("../../main/resources/META-INF/resources/console/v2/assets/client-projects.js");

const local = {id: "project-a", source: "local", state: "ACTIVE"};
const device = {id: "device-project", source: "client", state: "ACTIVE"};
const localHeaders = {"X-CM-Agent-Local-Project": "1"};
const deviceHeaders = {"X-CM-Agent-Client-Project": "1"};
const requestId = "00000000-0000-4000-8000-000000000021";
const host = {crypto: {randomUUID: () => requestId}, setTimeout};
const bounds = () => ({signal: new AbortController().signal, isCurrent: () => true});
const chunk = {path: "README.md", content: "示例正文", offset: 0, nextOffset: 12,
    totalBytes: 24, hasMore: true, sha256: "a".repeat(64)};

test("本机目录、文本与文件名搜索沿用同源只读接口和来源标头", async () => {
    const calls = [], gate = bounds();
    const reader = createReader({project: local, headers: localHeaders, request: async (url, options) => calls.push({url, options})});
    await reader.list("模块 A", "请求/游标", gate);
    await reader.read("模块 A/README.md", 12, gate);
    await reader.search("README 修改", gate);
    assert.deepEqual(calls.map(call => new URL(call.url, "http://test.invalid").pathname), [
        "/api/projects/project-a/files", "/api/projects/project-a/text", "/api/projects/project-a/search"
    ]);
    const params = calls.map(call => new URL(call.url, "http://test.invalid").searchParams);
    assert.deepEqual(Object.fromEntries(params[0]), {path: "模块 A", limit: "100", cursor: "请求/游标"});
    assert.deepEqual(Object.fromEntries(params[1]), {path: "模块 A/README.md", offset: "12", maxBytes: "65536"});
    assert.deepEqual(Object.fromEntries(params[2]), {query: "README 修改", content: "false"});
    for (const {options} of calls) {
        assert.equal(options.method, undefined);
        assert.equal(options.signal, gate.signal);
        assert.deepEqual(options.headers, localHeaders);
    }
});

test("配对设备只提交带原请求号的读取任务并复用轮询", async () => {
    const calls = [];
    const reader = createReader({project: device, headers: deviceHeaders, host, client, request: async (url, options) => {
        calls.push({url, options});
        return options.method === "POST"
            ? {requestId, expiresAt: new Date(Date.now() + 5000).toISOString()}
            : {requestId, state: "SUCCEEDED", output: chunk};
    }});
    assert.deepEqual(await reader.read("README.md", 0, bounds()), chunk);
    assert.deepEqual(calls.map(call => call.url), [
        "/api/client-projects/device-project/queries", "/api/client-projects/queries/" + requestId
    ]);
    assert.deepEqual(JSON.parse(calls[0].options.body), {
        requestId, kind: "READ", path: "README.md", cursor: "", limit: 100,
        offset: 0, maxBytes: 65536, query: "", content: false
    });
    assert.ok(calls.every(call => call.options.headers === deviceHeaders));
});

test("设备回执编号不一致或项目已切换时不会继续查询", async () => {
    for (const mismatch of [true, false]) {
        let calls = 0;
        const reader = createReader({project: device, headers: deviceHeaders, client, host,
            request: async () => {
                calls++;
                return {requestId: mismatch ? "other" : requestId, expiresAt: new Date(Date.now() + 5000).toISOString()};
            }});
        const expected = mismatch ? /原请求编号/ : /工作区已离开/;
        await assert.rejects(reader.list("", "", {...bounds(), isCurrent: () => false}), expected);
        assert.equal(calls, 1);
    }
});

test("设备查询失败保留回执关联编号，忽略不可显示的响应正文", async () => {
    const id = "00000000-0000-4000-8000-000000000022";
    const reader = createReader({project: device, request: async (_, options) => options.method === "POST"
        ? {requestId, expiresAt: new Date(Date.now() + 5000).toISOString()}
        : {requestId, state: "FAILED", errorCode: "CLIENT_PROJECT_QUERY_FAILED", errorId: id,
            error: "不应显示的内部路径和错误正文"}, headers: deviceHeaders, client, host});
    await assert.rejects(reader.list("", "", bounds()), error => {
        const message = failureText(error, "文件列表读取");
        assert.match(message, /配对设备未完成本次读取/);
        assert.ok(message.includes(id));
        assert.doesNotMatch(message, /不应显示/);
        return true;
    });
});

test("继续读取须命中相同路径、偏移和完整文件摘要", () => {
    assert.equal(checkedChunk(chunk, "README.md", 0, null), chunk);
    const next = {...chunk, offset: 12, nextOffset: 24, hasMore: false};
    assert.equal(checkedChunk(next, "README.md", 12, chunk), next);
    assert.throws(() => checkedChunk({...next, sha256: "b".repeat(64)}, "README.md", 12, chunk),
        error => error.code === "FILE_PREVIEW_VERSION_CHANGED");
    for (const bad of [{...chunk, path: "elsewhere"}, {...chunk, nextOffset: 0}]) {
        assert.throws(() => checkedChunk(bad, "README.md", 0, null),
            error => error.code === "FILE_PREVIEW_INVALID_TEXT");
    }
});

test("权限错误保留服务端的编号但不显示原始错误文本", () => {
    const error = Object.assign(new Error("internal URL, fixture sensitive message and stack"), {
        status: 403, code: "PROJECT_FILE_ACCESS_DENIED", errorId: "file-denied-01"
    });
    const text = failureText(error, "文件预览");
    assert.match(text, /没有权限/);
    assert.match(text, /PROJECT_FILE_ACCESS_DENIED.*file-denied-01/);
    assert.doesNotMatch(text, /internal|sensitive|stack/);
});

test("面板按来源标注本机或配对设备、提供项目文件引用到对话回调，且 focusSearch 不额外发起根目录 LIST", async () => {
    const nodes = [];
    class FakeElement {
        constructor(tag = "div") {
            this.tagName = tag.toUpperCase(); this.children = []; this.attributes = new Map(); this.dataset = {};
            this.hidden = false; this.disabled = false; this.value = ""; this.textContent = ""; this.title = "";
            this.focused = false; this.listeners = new Map();
        }
        setAttribute(k, v) { this.attributes.set(k, String(v)); if (k === "hidden") this.hidden = true; }
        getAttribute(k) { return this.attributes.has(k) ? this.attributes.get(k) : null; }
        append(...items) { this.children.push(...items); }
        replaceChildren(...items) { this.children = [...items]; }
        contains(target) { return this.children.includes(target); }
        addEventListener(type, fn) { const list = this.listeners.get(type) || []; list.push(fn); this.listeners.set(type, list); }
        dispatchEvent(event) { for (const fn of this.listeners.get(event.type) || []) fn(event); }
        closest(sel) { return sel === "button" && this.tagName === "BUTTON" ? this : null; }
        focus() { this.focused = true; }
        remove() {}
    }
    const filter = new FakeElement("input"), items = new FakeElement("div"), code = new FakeElement("div");
    const projectLabel = new FakeElement("span"), sourceLabel = new FakeElement("span"), dirLabel = new FakeElement("span");
    const title = new FakeElement("h3"), manage = new FakeElement("div");
    const listStatus = new FakeElement("p"), textStatus = new FakeElement("p");
    const buttons = {
        up: new FakeElement("button"), "refresh-list": new FakeElement("button"),
        "more-list": new FakeElement("button"), "refresh-text": new FakeElement("button"),
        "more-text": new FakeElement("button"), "reference-file": new FakeElement("button")
    };
    const selectors = {
        "[data-file-items]": items, "[data-file-code]": code, "#v3ProjectFileFilter": filter,
        "[data-file-project]": projectLabel, "[data-file-source]": sourceLabel, "[data-file-directory]": dirLabel,
        "[data-file-title]": title, "[data-file-management]": manage,
        "[data-file-list-status]": listStatus, "[data-file-text-status]": textStatus,
        "[data-file-action='up']": buttons.up, "[data-file-action='refresh-list']": buttons["refresh-list"],
        "[data-file-action='more-list']": buttons["more-list"], "[data-file-action='refresh-text']": buttons["refresh-text"],
        "[data-file-action='more-text']": buttons["more-text"], "[data-file-action='reference-file']": buttons["reference-file"]
    };
    let insertedMarkup = "";
    const panelNode = new FakeElement("section");
    panelNode.querySelector = (sel) => selectors[sel] || null;
    const container = {
        insertAdjacentHTML(_pos, html) { insertedMarkup = html; nodes.push(panelNode); },
        get lastElementChild() { return panelNode; },
        append() {}
    };
    const fakeDocument = {
        activeElement: null,
        createElement: (tag) => new FakeElement(tag)
    };
    const calls = [];
    const referenced = [];
    const panel = createPanel({
        document: fakeDocument,
        host: {AbortController, CmAgentClientProjects: client, crypto: host.crypto, setTimeout},
        container,
        managementLink: new FakeElement("a"),
        onReferenceFile(filePath) {
            const duplicate = referenced.includes(filePath);
            if (!duplicate) referenced.push(filePath);
            return {ok: true, added: !duplicate, duplicate};
        }
    });
    assert.match(insertedMarkup, /data-file-action="reference-file"/);
    assert.doesNotMatch(insertedMarkup, /将在后续版本开放/);

    panel.setProject({...device, name: "win-box"}, {
        headers: deviceHeaders,
        valid: () => true,
        request: async (url, options) => {
            const body = options?.body ? JSON.parse(options.body) : null;
            calls.push({url, body});
            if (options?.method === "POST") {
                return {requestId, expiresAt: new Date(Date.now() + 5000).toISOString()};
            }
            const lastKind = calls.filter(item => item.body).at(-1)?.body?.kind;
            if (lastKind === "READ") return {requestId, state: "SUCCEEDED", output: chunk};
            return {requestId, state: "SUCCEEDED", output: {matches: [{path: "README.md"}], partial: false}};
        }
    });
    assert.equal(sourceLabel.textContent, "配对设备");
    assert.equal(sourceLabel.hidden, false);
    assert.equal(buttons["reference-file"].hidden, true, "未预览文件前隐藏引用按钮");

    // 在面板展开前通过 focusSearch 登记搜索词，展开时只发一次 SEARCH，不再发冗余 LIST。
    assert.equal(panel.focusSearch("README"), true);
    assert.equal(filter.value, "README");
    assert.equal(filter.focused, true);
    panel.setVisible(true);
    await new Promise(resolve => setTimeout(resolve, 20));
    const postCalls = calls.filter(item => item.body);
    assert.equal(postCalls.length, 1);
    assert.equal(postCalls[0].body.kind, "SEARCH");
    assert.equal(postCalls[0].body.query, "README");

    // 点击搜索结果中的 README.md 读取正文，引用按钮出现并可一键回调路径（绝不拼接正文）。
    const row = items.children[0];
    assert.equal(row.dataset.previewPath, "README.md");
    panelNode.dispatchEvent({type: "click", target: row});
    await new Promise(resolve => setTimeout(resolve, 20));
    assert.equal(buttons["reference-file"].hidden, false);
    assert.equal(buttons["reference-file"].textContent, "引用到对话");
    panelNode.dispatchEvent({type: "click", target: buttons["reference-file"]});
    assert.deepEqual(referenced, ["README.md"]);
    assert.equal(buttons["reference-file"].textContent, "已引用到对话");
    panelNode.dispatchEvent({type: "click", target: buttons["reference-file"]});
    assert.equal(buttons["reference-file"].textContent, "已在引用中");

    // 面板完成过首次读取后切到其他标签（visible=false），再次通过工作台搜索触发 focusSearch 仍应立即执行 SEARCH。
    panel.setVisible(false);
    assert.equal(panel.focusSearch("pom.xml"), true);
    panel.setVisible(true);
    await new Promise(resolve => setTimeout(resolve, 20));
    const afterReopen = calls.filter(item => item.body && item.body.kind === "SEARCH");
    assert.equal(afterReopen.length, 2);
    assert.equal(afterReopen[1].body.query, "pom.xml");
    panel.dispose();
});

test("普通会话参考资料 reader 与 workspace 变体支持会话/草稿查询参数、独立搜索框 ID 及 410/413 错误提示", async () => {
    const calls = [];
    const draftReader = createReader({
        project: {
            id: "draft:agent-1:SELECTED:ws-1:0:0",
            source: "workspace",
            endpoint: "/api/agents/agent-1/workspaces",
            baseParams: {mode: "SELECTED", workspaceId: "ws-1"}
        },
        headers: {},
        request: async (url, options) => { calls.push({url, options}); return {items: []}; }
    });
    const gate = bounds();
    await draftReader.list("docs", "", gate);
    await draftReader.search("spec", gate);
    await draftReader.read("docs/spec.md", 64, gate);
    assert.deepEqual(calls.map(c => new URL(c.url, "http://test.invalid").pathname), [
        "/api/agents/agent-1/workspaces/files",
        "/api/agents/agent-1/workspaces/search",
        "/api/agents/agent-1/workspaces/text"
    ]);
    assert.deepEqual(Object.fromEntries(new URL(calls[0].url, "http://test.invalid").searchParams),
        {mode: "SELECTED", workspaceId: "ws-1", path: "docs", limit: "100"});
    assert.deepEqual(Object.fromEntries(new URL(calls[1].url, "http://test.invalid").searchParams),
        {mode: "SELECTED", workspaceId: "ws-1", query: "spec"});
    assert.deepEqual(Object.fromEntries(new URL(calls[2].url, "http://test.invalid").searchParams),
        {mode: "SELECTED", workspaceId: "ws-1", path: "docs/spec.md", offset: "64", maxBytes: "65536"});

    // workspace 变体使用 #v3WorkspaceFileFilter 避免与项目面板 #v3ProjectFileFilter 重名，且不展示项目 D1 底栏。
    class SimpleEl {
        constructor(tag = "div") { this.tagName = tag.toUpperCase(); this.children = []; this.dataset = {}; this.hidden = false; this.disabled = false; this.value = ""; this.textContent = ""; this.title = ""; }
        setAttribute() {} getAttribute() { return null; }
        append(...n) { this.children.push(...n); } replaceChildren(...n) { this.children = [...n]; }
        contains(n) { return this.children.includes(n); } addEventListener() {} focus() {} remove() {}
    }
    const filter = new SimpleEl("input"), items = new SimpleEl("div"), code = new SimpleEl("div");
    const projectLabel = new SimpleEl("span"), sourceLabel = new SimpleEl("span"), dirLabel = new SimpleEl("span");
    const title = new SimpleEl("h3"), manage = new SimpleEl("div"), listStatus = new SimpleEl("p"), textStatus = new SimpleEl("p");
    const selectors = {
        "[data-file-items]": items, "[data-file-code]": code, "#v3WorkspaceFileFilter": filter,
        "[data-file-project]": projectLabel, "[data-file-source]": sourceLabel, "[data-file-directory]": dirLabel,
        "[data-file-title]": title, "[data-file-management]": manage, "[data-file-list-status]": listStatus, "[data-file-text-status]": textStatus,
        "[data-file-action='up']": new SimpleEl("button"), "[data-file-action='refresh-list']": new SimpleEl("button"),
        "[data-file-action='more-list']": new SimpleEl("button"), "[data-file-action='refresh-text']": new SimpleEl("button"),
        "[data-file-action='more-text']": new SimpleEl("button")
    };
    let html = "";
    const panelNode = new SimpleEl("section");
    panelNode.querySelector = sel => selectors[sel] || null;
    const container = { insertAdjacentHTML(_p, markup) { html = markup; }, get lastElementChild() { return panelNode; }, append() {} };
    const wsPanel = createPanel({
        document: {activeElement: null, createElement: tag => new SimpleEl(tag)},
        host: {AbortController, setTimeout},
        container,
        variant: "workspace"
    });
    assert.match(html, /id="v3WorkspaceFileFilter"/);
    assert.match(html, /data-file-variant="workspace"/);
    assert.match(html, /自动只读注入模型，无需手动引用/);
    assert.doesNotMatch(html, /data-files-slot="project-extra"/);
    assert.equal(wsPanel.hasActive(), false);
    wsPanel.setProject({
        id: "conv-1:agent-1:IMPORTED:b1:1:0",
        source: "workspace",
        endpoint: "/api/agents/agent-1/conversations/conv-1/workspace",
        sourceLabel: "已导入快照",
        name: "本机笔记"
    }, {request: async () => ({items: []}), headers: {}, valid: () => true});
    assert.equal(wsPanel.hasActive(), true);
    assert.equal(sourceLabel.textContent, "已导入快照");
    assert.equal(projectLabel.textContent, "本机笔记");
    wsPanel.dispose();

    const revoked = failureText(Object.assign(new Error("raw"), {status: 410, code: "WORKSPACE_CONTEXT_REVOKED", errorId: "err-410"}), "文件预览");
    assert.match(revoked, /已撤销或过期/);
    assert.match(revoked, /WORKSPACE_CONTEXT_REVOKED.*err-410/);
    const tooLarge = failureText(Object.assign(new Error("raw"), {status: 413, code: "WORKSPACE_CONTEXT_LIMIT_EXCEEDED", errorId: "err-413"}), "文件预览");
    assert.match(tooLarge, /超出服务端读取预算/);
});

test("项目文件预览支持正文脱敏搜索、摘要展示及项目重命名同步标题", async () => {
    const localCalls = [];
    const localReader = createReader({
        project: local,
        headers: localHeaders,
        request: async (url, options) => {
            localCalls.push({url, options});
            return {matches: []};
        }
    });
    await localReader.search("TODO", bounds(), {content: true});
    assert.deepEqual(
        Object.fromEntries(new URL(localCalls[0].url, "http://test.invalid").searchParams),
        {query: "TODO", content: "true"}
    );

    const deviceCalls = [];
    const deviceReader = createReader({
        project: device,
        headers: deviceHeaders,
        host,
        client,
        request: async (url, options) => {
            deviceCalls.push({url, options});
            return options.method === "POST"
                ? {requestId, expiresAt: new Date(Date.now() + 5000).toISOString()}
                : {requestId, state: "SUCCEEDED", output: {matches: []}};
        }
    });
    await deviceReader.search("token", bounds(), {content: true});
    assert.equal(JSON.parse(deviceCalls[0].options.body).content, true);

    class FakeEl {
        constructor(tag = "div") {
            this.tagName = tag.toUpperCase(); this.children = []; this.attributes = new Map(); this.dataset = {};
            this.hidden = false; this.disabled = false; this.checked = false; this.value = ""; this.textContent = "";
            this.title = ""; this.className = ""; this.listeners = new Map();
        }
        setAttribute(k, v) { this.attributes.set(k, String(v)); if (k === "hidden") this.hidden = true; }
        getAttribute(k) { return this.attributes.has(k) ? this.attributes.get(k) : null; }
        append(...items) { this.children.push(...items); }
        replaceChildren(...items) { this.children = [...items]; }
        contains(target) { return this.children.includes(target); }
        addEventListener(type, fn) { const list = this.listeners.get(type) || []; list.push(fn); this.listeners.set(type, list); }
        dispatchEvent(event) { for (const fn of this.listeners.get(event.type) || []) fn(event); }
        closest(sel) { return sel === "button" && this.tagName === "BUTTON" ? this : null; }
        focus() {}
        remove() {}
    }
    const filter = new FakeEl("input"), contentToggle = new FakeEl("input");
    const items = new FakeEl("div"), code = new FakeEl("div");
    const projectLabel = new FakeEl("span"), sourceLabel = new FakeEl("span"), dirLabel = new FakeEl("span");
    const title = new FakeEl("h3"), manage = new FakeEl("div");
    const listStatus = new FakeEl("p"), textStatus = new FakeEl("p");
    const selectors = {
        "[data-file-items]": items, "[data-file-code]": code, "#v3ProjectFileFilter": filter,
        "[data-file-search-content]": contentToggle,
        "[data-file-project]": projectLabel, "[data-file-source]": sourceLabel, "[data-file-directory]": dirLabel,
        "[data-file-title]": title, "[data-file-management]": manage,
        "[data-file-list-status]": listStatus, "[data-file-text-status]": textStatus,
        "[data-file-action='up']": new FakeEl("button"), "[data-file-action='refresh-list']": new FakeEl("button"),
        "[data-file-action='more-list']": new FakeEl("button"), "[data-file-action='refresh-text']": new FakeEl("button"),
        "[data-file-action='more-text']": new FakeEl("button"), "[data-file-action='reference-file']": new FakeEl("button")
    };
    const panelNode = new FakeEl("section");
    panelNode.querySelector = sel => selectors[sel] || null;
    let markup = "";
    const container = {
        insertAdjacentHTML(_pos, html) { markup = html; },
        get lastElementChild() { return panelNode; },
        append() {}
    };
    const panel = createPanel({
        document: {activeElement: null, createElement: tag => new FakeEl(tag)},
        host: {AbortController, setTimeout},
        container
    });
    assert.match(markup, /data-file-search-content/);

    const panelCalls = [];
    const access = {
        headers: localHeaders,
        valid: () => true,
        request: async (url) => {
            panelCalls.push(url);
            if (url.includes("/search?")) {
                return {
                    matches: [
                        {path: "src/App.java", contentMatch: true, excerpt: "匹配 <script>alert(1)</script> 正文"},
                        {path: "docs/guide.md", contentMatch: false, excerpt: ""}
                    ],
                    scanned: 12,
                    skipped: 2,
                    partial: true
                };
            }
            return {items: []};
        }
    };
    panel.setProject({...local, name: "初始项目名"}, access);
    panel.setVisible(true);
    await new Promise(resolve => setTimeout(resolve, 15));
    assert.equal(projectLabel.textContent, "初始项目名");

    filter.value = "alert";
    contentToggle.checked = true;
    panelNode.dispatchEvent({
        type: "submit",
        target: {matches: sel => sel === ".v3-file-filter"},
        preventDefault() {}
    });
    await new Promise(resolve => setTimeout(resolve, 15));

    const searchCall = panelCalls.find(url => url.includes("/search?"));
    assert.ok(searchCall, "提交筛选表单应发起搜索");
    assert.equal(new URL(searchCall, "http://test.invalid").searchParams.get("content"), "true");
    assert.equal(items.children.length, 2);
    const firstRow = items.children[0];
    assert.equal(firstRow.children.some(child => child.className === "v3-file-kind" && child.textContent === "正文"), true);
    const copyNode = firstRow.children.find(child => child.className === "v3-file-row-copy");
    assert.ok(copyNode);
    const excerptNode = copyNode.children.find(child => child.className === "v3-file-excerpt");
    assert.ok(excerptNode);
    assert.equal(excerptNode.textContent, "匹配 <script>alert(1)</script> 正文");
    assert.match(listStatus.textContent, /找到 2 项 · 扫描 12 项 · 跳过 2 项 · 结果达到预算/);

    // 同一项目重命名后，工具栏项目名即时刷新且不重拉列表。
    const callCountBeforeRename = panelCalls.length;
    panel.setProject({...local, name: "已重命名项目"}, access);
    assert.equal(projectLabel.textContent, "已重命名项目");
    assert.equal(panelCalls.length, callCountBeforeRename);
    panel.dispose();
});
