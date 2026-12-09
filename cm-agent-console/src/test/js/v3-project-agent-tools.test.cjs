const test = require("node:test");
const assert = require("node:assert/strict");
const fs = require("node:fs");
const path = require("node:path");
const vm = require("node:vm");

const core = require("../../main/resources/META-INF/resources/assets/console-core.js");
const resourcesRoot = path.join(__dirname, "../../main/resources/META-INF/resources");
const appSource = fs.readFileSync(path.join(resourcesRoot, "assets/app.js"), "utf8");
const chatHtml = fs.readFileSync(path.join(resourcesRoot, "console/v3/chat.html"), "utf8");
const toolsHtml = fs.readFileSync(path.join(resourcesRoot, "console/v3/tools.html"), "utf8");

function extractConst(source, name) {
    const match = source.match(new RegExp(
        `const ${name} = Object\\.freeze\\(\\{[\\s\\S]*?\\n    \\}\\);|const ${name} = Object\\.freeze\\(\\[[\\s\\S]*?\\n    \\]\\);`
    ));
    assert.ok(match, `未找到常量定义：${name}`);
    return match[0];
}

function extractFunction(source, name) {
    const match = source.match(new RegExp(`(?:async )?function ${name}\\([^\\n]*\\) \\{[\\s\\S]*?\\n    \\}`));
    assert.ok(match, `未找到目标函数：${name}`);
    return match[0];
}

function createFakeElement(tag, opts = {}) {
    const classes = new Set((opts.className || "").split(/\s+/).filter(Boolean));
    const attrs = {};
    const listeners = {};
    const el = {
        tag,
        id: opts.id || "",
        className: opts.className || "",
        textContent: opts.text || "",
        hidden: Boolean(opts.hidden),
        disabled: Boolean(opts.disabled),
        value: opts.value || "",
        dataset: {},
        children: [],
        classList: {
            toggle(name, force) {
                const active = force === undefined ? !classes.has(name) : Boolean(force);
                if (active) classes.add(name); else classes.delete(name);
                return active;
            },
            contains(name) { return classes.has(name); }
        },
        setAttribute(k, v) { attrs[k] = String(v); },
        getAttribute(k) { return attrs[k]; },
        append(...nodes) { this.children.push(...nodes); },
        replaceChildren(...nodes) { this.children = [...nodes]; },
        addEventListener(type, fn) { (listeners[type] ||= []).push(fn); },
        click() { (listeners.click || []).forEach((fn) => fn()); },
        querySelectorAll(selector) {
            if (selector === "button") {
                return this.children.filter((c) => c.tag === "button");
            }
            return [];
        }
    };
    return el;
}

test("V3 聊天页包含本机项目 Agent 权限提示条与一键开启控件", () => {
    for (const id of [
        "v3ProjectAgentToolsBar",
        "v3ProjectAgentToolsText",
        "v3ProjectAgentGrantReadBtn",
        "v3ProjectAgentGrantFullBtn",
        "v3ProjectAgentManageLink"
    ]) {
        assert.match(chatHtml, new RegExp(`id="${id}"`), `chat.html 缺少元素 #${id}`);
    }
});

test("聊天页项目能力状态条按可读与管理权限切换按钮，并支持一键开启只读", async () => {
    const bar = createFakeElement("div", {id: "v3ProjectAgentToolsBar", hidden: true});
    const text = createFakeElement("span", {id: "v3ProjectAgentToolsText"});
    const readBtn = createFakeElement("button", {id: "v3ProjectAgentGrantReadBtn", hidden: true});
    const fullBtn = createFakeElement("button", {id: "v3ProjectAgentGrantFullBtn", hidden: true});
    const manageLink = createFakeElement("a", {id: "v3ProjectAgentManageLink", hidden: true});
    const chatAgentSelect = createFakeElement("select", {id: "chatAgentSelect", value: "agent-1"});
    const chatFormStatus = createFakeElement("p", {id: "chatFormStatus"});

    const elements = {
        v3ProjectAgentToolsBar: bar,
        v3ProjectAgentToolsText: text,
        v3ProjectAgentGrantReadBtn: readBtn,
        v3ProjectAgentGrantFullBtn: fullBtn,
        v3ProjectAgentManageLink: manageLink,
        chatAgentSelect,
        chatFormStatus
    };
    const requests = [];
    const statusUpdates = [];
    const state = {
        chatProject: {id: "proj-1", source: "local"},
        selectedAgentId: "agent-1",
        chatProjectAgentTools: null
    };
    const sandbox = {
        $: (id) => elements[id] || null,
        state,
        sessionEpoch: core.createSessionEpochGate(),
        chatProjectToolsRevision: core.createLoadRevisionGate(),
        unifiedChat: () => true,
        setStatus: (el, msg, tone) => {
            if (el) el.textContent = msg;
            statusUpdates.push({msg, tone});
        },
        api: {
            request: async (url, options = {}) => {
                requests.push({url, options});
                if (options.method === "PUT") {
                    const body = JSON.parse(options.body);
                    return {
                        agentId: "agent-1",
                        profile: body.profile,
                        readable: body.profile !== "NONE",
                        manageable: true,
                        grantedTools: ["project_list_files", "project_read_file", "project_search_files"]
                    };
                }
                return {agentId: "agent-1", profile: "NONE", readable: false, manageable: true, grantedTools: []};
            }
        }
    };
    const script = [
        extractConst(appSource, "PROJECT_TOOL_PROFILE_LABELS"),
        extractFunction(appSource, "hideChatProjectAgentToolsBar"),
        extractFunction(appSource, "refreshChatProjectAgentTools"),
        extractFunction(appSource, "renderChatProjectAgentToolsBar"),
        extractFunction(appSource, "applyChatProjectAgentToolsProfile"),
        "({refreshChatProjectAgentTools, renderChatProjectAgentToolsBar, applyChatProjectAgentToolsProfile})"
    ].join("\n");
    const apiFns = vm.runInNewContext(script, sandbox);

    // 1. 普通成员看到未开通提示，不暴露开启按钮。
    apiFns.renderChatProjectAgentToolsBar({profile: "NONE", readable: false, manageable: false, grantedTools: []});
    assert.equal(bar.hidden, false);
    assert.equal(bar.dataset.state, "missing");
    assert.match(text.textContent, /联系管理员/);
    assert.equal(readBtn.hidden, true);
    assert.equal(fullBtn.hidden, true);
    assert.equal(manageLink.hidden, true);

    // 2. 管理员加载未开启状态时，展示“一键开启只读”与“开启读写与命令”。
    await apiFns.refreshChatProjectAgentTools("agent-1");
    assert.equal(requests[0].url, "/api/projects/tools/agents/agent-1");
    assert.equal(requests[0].options.headers["X-CM-Agent-Local-Project"], "1");
    assert.equal(bar.dataset.state, "missing");
    assert.equal(readBtn.hidden, false);
    assert.equal(fullBtn.hidden, false);
    assert.equal(fullBtn.textContent, "开启读写与命令");

    // 3. 点击一键开启只读后发送 PUT 并切换为就绪状态条。
    await apiFns.applyChatProjectAgentToolsProfile("READ_ONLY");
    assert.equal(requests[1].options.method, "PUT");
    assert.equal(requests[1].options.headers["X-CM-Agent-Local-Project"], "1");
    assert.deepEqual(JSON.parse(requests[1].options.body), {profile: "READ_ONLY"});
    assert.equal(bar.dataset.state, "ready");
    assert.match(text.textContent, /仅只读（3 项受管项目工具已就绪）/);
    assert.equal(readBtn.hidden, true);
    assert.equal(fullBtn.hidden, false);
    assert.equal(fullBtn.textContent, "升级为完整研发");
    assert.equal(manageLink.hidden, false);
    assert.equal(statusUpdates.at(-1).tone, "success");

    // 4. FULL 档位隐藏升级按钮，保留调整档位入口。
    apiFns.renderChatProjectAgentToolsBar({
        profile: "FULL", readable: true, manageable: true,
        grantedTools: new Array(11).fill("tool")
    });
    assert.equal(fullBtn.hidden, true);
    assert.equal(manageLink.hidden, false);
});

test("Agent 详情页渲染四档本机项目能力开关并按权限同步更新", async () => {
    const section = createFakeElement("section", {id: "agentProjectToolsSection", hidden: true});
    const requests = [];
    let reloadedTools = 0;
    let rerenderedAgent = null;
    const state = {selectedAgentId: "agent-9", selectedAgent: null};
    const sandbox = {
        $: (id) => (id === "agentProjectToolsSection" ? section : null),
        element: (tag, opts) => createFakeElement(tag, opts),
        state,
        sessionEpoch: core.createSessionEpochGate(),
        agentSkillRevision: core.createLoadRevisionGate(),
        setStatus: (el, msg, tone) => {
            el.textContent = msg;
            el.dataset.tone = tone;
        },
        loadTools: async () => { reloadedTools += 1; },
        renderAgentDetail: (agent) => { rerenderedAgent = agent; },
        loadAgentSkillBindings: async () => {},
        api: {
            request: async (url, options = {}) => {
                requests.push({url, options});
                if (options.method === "PUT") {
                    return {
                        agentId: "agent-9",
                        profile: "READ_WRITE",
                        readable: true,
                        manageable: true,
                        grantedTools: ["a", "b", "c", "d", "e", "f"]
                    };
                }
                return {id: "agent-9", name: "研发助手", toolIds: ["t1"]};
            }
        }
    };
    const script = [
        extractConst(appSource, "PROJECT_TOOL_PROFILES"),
        extractConst(appSource, "PROJECT_TOOL_PROFILE_LABELS"),
        extractFunction(appSource, "renderAgentProjectTools"),
        extractFunction(appSource, "updateAgentProjectToolsProfile"),
        "({renderAgentProjectTools})"
    ].join("\n");
    const {renderAgentProjectTools} = vm.runInNewContext(script, sandbox);

    // 1. 无管理权限时 4 档按钮全部禁用，仍展示当前档位状态。
    renderAgentProjectTools("agent-9", {profile: "READ_ONLY", readable: true, manageable: false, grantedTools: ["a", "b", "c"]});
    assert.equal(section.hidden, false);
    const readonlyGrid = section.children[2];
    const readonlyButtons = readonlyGrid.querySelectorAll("button");
    assert.equal(readonlyButtons.length, 4);
    assert.equal(readonlyButtons.every((b) => b.disabled), true);
    assert.equal(readonlyButtons[1].getAttribute("aria-pressed"), "true");

    // 2. 有管理权限时点击“读写（受控）”触发 PUT 同步并刷新工具与 Agent 详情。
    renderAgentProjectTools("agent-9", {profile: "NONE", readable: false, manageable: true, grantedTools: []});
    const manageableButtons = section.children[2].querySelectorAll("button");
    assert.equal(manageableButtons.every((b) => !b.disabled), true);
    manageableButtons[2].click();
    await new Promise((resolve) => setTimeout(resolve, 10));

    assert.equal(requests[0].url, "/api/projects/tools/agents/agent-9");
    assert.equal(requests[0].options.method, "PUT");
    assert.deepEqual(JSON.parse(requests[0].options.body), {profile: "READ_WRITE"});
    assert.equal(reloadedTools, 1);
    assert.equal(rerenderedAgent?.id, "agent-9");
    const updatedButtons = section.children[2].querySelectorAll("button");
    assert.equal(updatedButtons[2].getAttribute("aria-pressed"), "true");
    assert.match(section.children[3].textContent, /读写（受控）/);
});

test("V3 工具治理页右侧由 management-detail-stack 包裹，授权与调试面板位于固定项目工具目录之前", () => {
    const stackIndex = toolsHtml.indexOf('<div class="management-detail-stack">');
    const detailIndex = toolsHtml.indexOf('id="toolDetailPanel"');
    const grantIndex = toolsHtml.indexOf('id="grantForm"');
    const debugIndex = toolsHtml.indexOf('id="debugToolForm"');
    const catalogIndex = toolsHtml.indexOf('id="projectToolCatalogSection"');

    assert.ok(stackIndex > 0, "tools.html 右侧必须使用 .management-detail-stack 容器");
    assert.ok(detailIndex > stackIndex, "详情面板必须位于右侧堆叠容器内");
    assert.ok(grantIndex > detailIndex && grantIndex < catalogIndex, "授予 Agent 使用权必须排在固定项目工具目录之前");
    assert.ok(debugIndex > grantIndex && debugIndex < catalogIndex, "调用 Tool 必须排在固定项目工具目录之前");
    assert.doesNotMatch(toolsHtml, /在聊天区新建项目会话时也会按需为所选 Agent 补齐缺失授权/);
});

