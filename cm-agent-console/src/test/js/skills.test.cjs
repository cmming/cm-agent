const assert = require("node:assert/strict");
const path = require("node:path");
const test = require("node:test");
require("../../main/resources/META-INF/resources/assets/console-core.js");

const skills = require(path.resolve(
    __dirname,
    "../../main/resources/META-INF/resources/console/v2/assets/skills.js"
));

test("迟到的技能详情响应不能覆盖当前选择", () => {
    let session = 1;
    const scope = skills.createRequestScope(() => session);
    const skillA = scope.issue("detail");
    const skillB = scope.issue("detail");

    assert.equal(scope.isCurrent(skillA), false);
    assert.equal(scope.isCurrent(skillB), true);

    session = 2;
    assert.equal(scope.isCurrent(skillB), false);
});

test("只有同一候选和映射修订的已通过试运行才能开启发布", () => {
    const trial = {
        status: "PASSED",
        qualifiesRelease: true,
        versionId: "candidate-v2",
        mappingRevision: 7
    };

    assert.equal(skills.canPublishTrial(trial, "candidate-v2", 7), true);
    assert.equal(skills.canPublishTrial({...trial, status: "NOT_TRIGGERED"}, "candidate-v2", 7), false);
    assert.equal(skills.canPublishTrial(trial, "candidate-v3", 7), false);
    assert.equal(skills.canPublishTrial(trial, "candidate-v2", 8), false);
});

test("从预检接口的 check 字段读取结构预检状态", () => {
    assert.equal(skills.preflightStatus({check: {status: "PASSED"}, items: []}), "PASSED");
    assert.equal(skills.preflightStatus({check: {status: "FAILED"}, items: []}), "FAILED");
    assert.equal(skills.preflightStatus({summary: {status: "PASSED"}}), "未知");
});

test("试运行 Agent 选择仅包含当前租户已启用且具有标识的 Agent", () => {
    const enabled = {id: "agent-1", name: "分析 Agent", enabled: true};
    assert.deepEqual(skills.eligibleTrialAgents([
        enabled,
        {id: "agent-2", name: "已停用 Agent", enabled: false},
        {name: "缺少标识", enabled: true},
        null
    ]), [enabled]);
    assert.deepEqual(skills.eligibleTrialAgents(null), []);
});

test("试运行预览将运行和发布状态映射为可读中文", () => {
    assert.equal(skills.runStatusLabel("WAITING_APPROVAL"), "等待审批");
    assert.equal(skills.runStatusLabel("SUCCEEDED"), "成功");
    assert.equal(skills.trialStatusLabel("NOT_TRIGGERED"), "运行完成，但未读取目标技能");
});

test("TEST 恢复只查询原 Run 和审批，不自动重放决定", async () => {
    const calls = [];
    const trial = {runId: "run", status: "FAILED", preview: {status: "DENIED", errorMessage: "工具审批已过期"}};
    const approval = {status: "EXPIRED", canDecide: false};
    const loaded = await skills.loadTrialState(async (url, options) => {
        calls.push({url, options});
        return url.endsWith("/current") ? approval : trial;
    }, "skill", "run");
    assert.deepEqual(loaded, {trial, approval});
    assert.deepEqual(calls, [
        {url: "/api/skills/skill/trials/run", options: undefined},
        {url: "/api/skills/skill/trials/run/approvals/current", options: undefined}
    ]);
});

// 简化 DOM 仅承载事件和文本，回归真实页面编排；布局验收由浏览器单独执行。
function trialPageHarness({permissions = ["skill:write", "agent:read", "agent:run"], summary = {name: "sandbox-smoke-test", versionNo: 1, candidateVersionId: "candidate", publishedVersionId: "published"}, versionUpload, createUpload, preflightResponse, expired = false, failQuery = false, previous = false, terminalApprovalStatus = "EXPIRED", startStatuses = []} = {}) {
    class Node {
        constructor(tag) { this.tag = tag; this.children = []; this.dataset = {}; this.listeners = {}; this.value = ""; this.files = []; this.className = ""; this.textContent = ""; this.classList = {add() {}, remove() {}, toggle() {}}; }
        append(...nodes) { this.children.push(...nodes); }
        replaceChildren(...nodes) { this.children = nodes; }
        setAttribute() {}
        addEventListener(name, callback) { this.listeners[name] = callback; }
        querySelectorAll(selector) { return this.all().filter((node) => selector === "input, button" ? ["input", "button"].includes(node.tag) : selector === "button" ? node.tag === "button" : node.className.split(" ").includes(selector.slice(1))); }
        all() { return [this, ...this.children.flatMap((node) => node.all())]; }
        async fire(name) { if (!this.disabled) await this.listeners[name]?.({preventDefault() {}}); }
    }
    const ids = new Map();
    const document = {createElement: (tag) => new Node(tag), getElementById: (id) => {
        if (!ids.has(id)) ids.set(id, new Node("div"));
        return ids.get(id);
    }};
    const stored = new Map(previous ? [["cm-agent.skill-trial.skill", "run"]] : []);
    const oldWindow = global.window;
    global.window = {sessionStorage: {getItem: (key) => stored.get(key), setItem: (key, value) => stored.set(key, value), removeItem: (key) => stored.delete(key)}};
    const requests = [];
    let terminal = expired;
    const approval = () => ({approvalId: "approval", runId: "run", status: terminal ? terminalApprovalStatus : "PENDING", canDecide: !terminal, version: 1, items: [{itemId: "item", toolName: "测试工具"}], expiresAt: "2026-09-30T12:00:00Z"});
    const trial = () => ({runId: "run", status: terminal ? "FAILED" : "WAITING_APPROVAL", preview: {status: terminal ? "DENIED" : "WAITING_APPROVAL", errorMessage: terminal ? "工具审批已过期" : ""}});
    const api = {request: async (url, options) => {
        requests.push({url, options});
        if (url === "/api/skills?page=0&size=50") return {items: [{id: "skill"}]};
        if (url === "/api/skills/skill") return {summary: {...summary}, resources: []};
        if (url === "/api/skills" && options?.method === "POST") return createUpload ? createUpload(url, options) : {summary: {...summary, id: "skill"}};
        if (url.endsWith("/dependencies")) return {revision: 1, items: []};
        if (url.endsWith("/versions") && options?.method === "POST") return versionUpload ? versionUpload(url, options) : {summary};
        if (url.endsWith("/versions")) return [{versionId: "published", versionNo: 1, state: "CURRENT_PUBLISHED"}];
        if (url.includes("/preflights?") && options?.method === "POST") return preflightResponse || {check: {status: "PASSED"}, items: []};
        if (url === "/api/agents") return [{id: "agent", enabled: true}];
        if (url.endsWith("/decisions")) { terminal = true; throw new Error("审批已过期（错误编号：expiry-test）"); }
        if (url.endsWith("/trials") && options?.method === "POST") {
            const status = startStatuses.shift();
            return status ? {...trial(), status, qualifiesRelease: status === "PASSED", versionId: "candidate", mappingRevision: 1} : trial();
        }
        if (failQuery && terminal) throw new Error("查询暂时不可用");
        if (url.endsWith("/current")) return approval();
        if (url.endsWith("/trials/run")) return trial();
        throw new Error(`未配置测试接口：${url}`);
    }};
    const page = skills.createSkillPage({api, document, getSessionEpoch: () => 1, getPermissions: () => permissions});
    const flush = () => new Promise((resolve) => setImmediate(resolve));
    return {requests, stored, document, page, flush, find: (text) => document.getElementById("skillDetail").all().find((node) => node.textContent === text), nodes: () => document.getElementById("skillDetail").all(), restore: () => { global.window = oldWindow; }};
}

function chooseUpgradeFile(flow) {
    const form = flow.nodes().find((node) => node.className === "skill-version-upload-form");
    const input = form.all().find((node) => node.tag === "input");
    input.files = [new File(["测试 ZIP"], "sandbox-v2.zip", {type: "application/zip"})];
    return {form, input};
}

test("升级上传携带双指针并保持技能上下文，不发送旧单指针或发布请求", async () => {
    const summary = {id: "skill", name: "sandbox-smoke-test", versionNo: 1, candidateVersionId: null, publishedVersionId: "published"};
    const flow = trialPageHarness({summary, versionUpload: async () => {
        Object.assign(summary, {candidateVersionId: "candidate-v2", versionNo: 2});
        return {summary};
    }});
    try {
        await openTrialPage(flow);
        await chooseUpgradeFile(flow).form.fire("submit");
        const call = flow.requests.find((call) => call.options?.method === "POST");
        assert.equal(call.url, "/api/skills/skill/versions");
        assert.ok(call.options.body instanceof FormData);
        assert.equal(call.options.body.get("file").name, "sandbox-v2.zip");
        assert.equal(call.options.body.get("expectedCandidateVersionId"), null);
        assert.equal(call.options.body.get("expectedPublishedVersionId"), "published");
        assert.equal(call.options.body.get("expectedVersionId"), null);
        assert.match(flow.document.getElementById("skillPageStatus").textContent, /新候选已上传/);
        assert.ok(flow.find("v2"));
        assert.equal(flow.requests.filter((call) => call.options?.method === "POST").length, 1);
    } finally { flow.restore(); }
});

test("替换已有候选时发送其预期指针，相同内容不宣称新增版本", async () => {
    const flow = trialPageHarness();
    try {
        await openTrialPage(flow);
        await chooseUpgradeFile(flow).form.fire("submit");
        const call = flow.requests.find((call) => call.options?.method === "POST");
        assert.equal(call.options.body.get("expectedCandidateVersionId"), "candidate");
        assert.match(flow.document.getElementById("skillPageStatus").textContent, /未新增版本/);
    } finally { flow.restore(); }
});

test("候选冲突保留文件和错误编号，刷新只查询不重放上传", async () => {
    const flow = trialPageHarness({versionUpload: async () => {
        throw Object.assign(new Error("候选版本已变化（SKILL_CANDIDATE_CONFLICT，错误编号：upgrade-conflict）"), {code: "SKILL_CANDIDATE_CONFLICT"});
    }});
    try {
        await openTrialPage(flow);
        const {form, input} = chooseUpgradeFile(flow);
        await form.fire("submit");
        assert.equal(input.files[0].name, "sandbox-v2.zip");
        const result = form.all().find((node) => node.className === "form-status");
        assert.match(result.textContent, /upgrade-conflict.*刷新技能详情/);
        assert.equal(result.dataset.tone, "error");
        await flow.find("刷新技能详情").fire("click"); await flow.flush();
        assert.equal(flow.requests.filter((call) => call.options?.method === "POST").length, 1);
    } finally { flow.restore(); }
});

test("升级请求执行中拒绝重复提交，迟到结果不能覆盖刷新后的页面", async () => {
    let finish;
    const flow = trialPageHarness({versionUpload: () => new Promise((resolve) => { finish = resolve; })});
    try {
        await openTrialPage(flow);
        const {form, input} = chooseUpgradeFile(flow);
        const pending = form.fire("submit");
        assert.equal(input.disabled, true);
        assert.equal(flow.find("正在上传…").disabled, true);
        await form.fire("submit");
        await flow.page.reload();
        finish({summary: {candidateVersionId: "new"}}); await pending;
        assert.equal(flow.requests.filter((call) => call.options?.method === "POST").length, 1);
        assert.equal(flow.document.getElementById("skillPageStatus").textContent, "");
    } finally { flow.restore(); }
});

test("没有写权限时不展示升级入口，权限撤销后旧表单不能提交", async () => {
    const permissions = ["skill:read"];
    const flow = trialPageHarness({permissions});
    try {
        await openTrialPage(flow);
        assert.equal(flow.find("上传新版本"), undefined);
        permissions.push("skill:write");
        await openTrialPage(flow);
        const {form} = chooseUpgradeFile(flow);
        permissions.pop(); await form.fire("submit");
        assert.ok(flow.requests.every((call) => !call.options?.method));
    } finally { flow.restore(); }
});

test("升级缺少文件时给出就地提示且不发送请求", async () => {
    const flow = trialPageHarness();
    try {
        await openTrialPage(flow);
        await flow.nodes().find((node) => node.className === "skill-version-upload-form").fire("submit");
        assert.ok(flow.find("请选择新版本 ZIP 技能包。"));
        assert.ok(flow.requests.every((call) => !call.options?.method));
    } finally { flow.restore(); }
});

test("网络失败保留文件并提示先确认结果，不自动重试", async () => {
    const flow = trialPageHarness({versionUpload: async () => { throw new Error("网络连接失败，请稍后重试。"); }});
    try {
        await openTrialPage(flow);
        const {form, input} = chooseUpgradeFile(flow);
        await form.fire("submit");
        assert.equal(input.disabled, false);
        assert.ok(flow.nodes().some((node) => /先刷新详情确认上传结果/.test(node.textContent)));
        assert.equal(flow.requests.filter((call) => call.options?.method === "POST").length, 1);
    } finally { flow.restore(); }
});

test("技能版本状态显示中文且版本号使用真实 versionNo 字段", async () => {
    assert.equal(skills.versionStateLabel("CURRENT_PUBLISHED"), "当前正式版本");
    assert.equal(skills.versionStateLabel("PREVIOUSLY_PUBLISHED"), "曾发布，可回滚");
    assert.equal(skills.versionStateLabel("CANDIDATE"), "待验证候选");
    assert.equal(skills.versionStateLabel("UNPUBLISHED_HISTORY"), "未发布历史");
    const flow = trialPageHarness();
    try {
        await openTrialPage(flow);
        assert.ok(flow.find("v1"));
        assert.ok(flow.find("v1 · 当前正式版本"));
        assert.equal(flow.find("v—"), undefined);
    } finally { flow.restore(); }
});

test("新技能同名冲突引导升级且只发送创建请求", async () => {
    const flow = trialPageHarness({createUpload: async () => {
        throw Object.assign(new Error("同名技能已存在（SKILL_CONFLICT，错误编号：duplicate-test）"), {code: "SKILL_CONFLICT"});
    }});
    try {
        flow.page.mount(); await flow.flush();
        flow.document.getElementById("skillFile").files = [new File(["ZIP"], "same-name.zip")];
        await flow.document.getElementById("skillUploadForm").fire("submit");
        assert.match(flow.document.getElementById("skillPageStatus").textContent, /duplicate-test.*上传新版本/);
        assert.equal(flow.requests.filter((call) => call.options?.method === "POST").length, 1);
        assert.equal(flow.requests.at(-1).url, "/api/skills");
    } finally { flow.restore(); }
});

test("创建成功保留成功提示并自动选中导入的技能", async () => {
    const flow = trialPageHarness();
    try {
        flow.page.mount(); await flow.flush();
        flow.document.getElementById("skillFile").files = [new File(["ZIP"], "new.zip")];
        await flow.document.getElementById("skillUploadForm").fire("submit");
        assert.match(flow.document.getElementById("skillPageStatus").textContent, /技能已导入/);
        assert.ok(flow.find("sandbox-smoke-test"));
    } finally { flow.restore(); }
});

test("详情刷新后旧升级表单不能提交旧指针", async () => {
    const flow = trialPageHarness();
    try {
        await openTrialPage(flow);
        const {form} = chooseUpgradeFile(flow);
        await openTrialPage(flow);
        await form.fire("submit");
        assert.ok(flow.requests.every((call) => !call.options?.method));
    } finally { flow.restore(); }
});

test("刷新列表后恢复当前详情并允许新表单提交", async () => {
    const flow = trialPageHarness();
    try {
        flow.page.mount(); await flow.flush();
        await openTrialPage(flow);
        const oldForm = chooseUpgradeFile(flow).form;
        await flow.document.getElementById("refreshSkillsBtn").fire("click");
        const {form} = chooseUpgradeFile(flow);
        assert.notEqual(form, oldForm);
        await form.fire("submit");
        assert.equal(flow.requests.filter((call) => call.options?.method === "POST").length, 1);
    } finally { flow.restore(); }
});

test("已启用但未发布的候选不会显示为正式可用", async () => {
    const flow = trialPageHarness({summary: {name: "sandbox-smoke-test", enabled: true, versionNo: 1, candidateVersionId: "candidate", publishedVersionId: null}});
    try {
        await openTrialPage(flow);
        assert.ok(flow.find("已启用但尚未发布，暂不能用于正式运行"));
    } finally { flow.restore(); }
});

async function openTrialPage(flow) {
    await flow.page.reload();
    await flow.document.getElementById("skillList").children[0].fire("click");
    await flow.flush();
}

async function startWaitingTrial(flow) {
    await openTrialPage(flow);
    const nodes = flow.nodes();
    nodes.find((node) => node.tag === "select").value = "agent";
    nodes.find((node) => node.tag === "textarea").value = "测试";
    await nodes.find((node) => node.className === "skill-trial-form").fire("submit");
}

test("TEST 过期冲突后废弃旧按钮并查询权威终态和原因", async () => {
    const flow = trialPageHarness();
    try {
        await startWaitingTrial(flow);
        const oldSubmit = flow.find("提交审批决定");
        flow.nodes().find((node) => node.className === "inline-select").value = "APPROVE";
        await oldSubmit.fire("click");
        assert.equal(oldSubmit.disabled, true);
        assert.equal(flow.find("提交审批决定"), undefined);
        assert.ok(flow.find("高风险工具审批 · 审批已过期"));
        assert.ok(flow.find("工具审批已过期"));
        assert.ok(flow.nodes().some((node) => /expiry-test/.test(node.textContent)));
        assert.equal(flow.nodes().find((node) => node.className === "inline-select").disabled, true);
        await oldSubmit.fire("click");
        assert.equal(flow.requests.filter((call) => call.url.endsWith("/decisions")).length, 1);
    } finally { flow.restore(); }
});

test("TEST 响应丢失后权威审批已批准时不重放决定", async () => {
    const flow = trialPageHarness({terminalApprovalStatus: "APPROVED"});
    try {
        await startWaitingTrial(flow);
        flow.nodes().find((node) => node.className === "inline-select").value = "APPROVE";
        await flow.find("提交审批决定").fire("click");
        assert.ok(flow.find("高风险工具审批 · 已允许本次调用"));
        assert.equal(flow.find("提交审批决定"), undefined);
        assert.equal(flow.requests.filter((call) => call.url.endsWith("/decisions")).length, 1);
        assert.ok(flow.nodes().some((node) => /实际执行结果/.test(node.textContent)));
    } finally { flow.restore(); }
});

test("TEST 决定断线且查询失败持续锁定，刷新只 GET 并保留恢复标识", async () => {
    const flow = trialPageHarness({failQuery: true});
    try {
        await startWaitingTrial(flow);
        flow.nodes().find((node) => node.className === "inline-select").value = "APPROVE";
        await flow.find("提交审批决定").fire("click");
        assert.equal(flow.find("提交审批决定"), undefined);
        assert.ok(flow.nodes().some((node) => /expiry-test.*尚未确认结果/.test(node.textContent)));
        const before = flow.requests.length;
        await flow.find("刷新试运行状态").fire("click");
        assert.ok(flow.requests.slice(before).every((call) => !call.options));
        assert.equal(flow.stored.get("cm-agent.skill-trial.skill"), "run");
        assert.equal(flow.requests.filter((call) => call.options?.method === "POST").length, 2);
    } finally { flow.restore(); }
});

test("TEST 页面重载从保存 Run 查询过期状态，不重复 TEST 或审批", async () => {
    const flow = trialPageHarness({expired: true, previous: true});
    try {
        await openTrialPage(flow);
        await flow.flush();
        assert.ok(flow.find("工具审批已过期"));
        assert.ok(flow.find("高风险工具审批 · 审批已过期"));
        assert.equal(flow.find("提交审批决定"), undefined);
        assert.ok(flow.requests.every((call) => !call.options));
        assert.equal(flow.stored.size, 0);
    } finally { flow.restore(); }
});

for (const nextStatus of ["NOT_TRIGGERED", "WAITING_APPROVAL"]) {
    test(`新 TEST ${nextStatus} 不保留上一轮 PASSED 发布入口`, async () => {
        const flow = trialPageHarness({startStatuses: ["PASSED", nextStatus]});
        try {
            await startWaitingTrial(flow);
            assert.ok(flow.find("发布当前候选"));
            await flow.nodes().find((node) => node.className === "skill-trial-form").fire("submit");
            assert.equal(flow.find("发布当前候选"), undefined);
            assert.equal(flow.requests.filter((call) => call.url.endsWith("/releases")).length, 0);
        } finally { flow.restore(); }
    });
}

test("结构预检失败时渲染明细并全部使用中文状态标签", async () => {
    assert.equal(skills.preflightStatusLabel("PASSED_WITH_WARNINGS"), "结构预检通过（含可选依赖告警）");
    assert.equal(skills.preflightStatusLabel("FAILED"), "结构预检未通过");
    assert.equal(skills.preflightItemStatusLabel("MAPPING_MISSING"), "缺少工具映射");
    assert.equal(skills.preflightItemStatusLabel("GRANT_MISSING"), "缺少 Agent 工具授权");

    const flow = trialPageHarness({
        preflightResponse: {
            check: {status: "FAILED"},
            items: [
                {logicalKey: "search-web", required: true, status: "MAPPING_MISSING", message: "请先映射到租户工具", errorId: "err-pf-1"},
                {logicalKey: "export-doc", required: false, status: "OPTIONAL_WARNING", message: "可选工具未启用"}
            ]
        }
    });
    try {
        await openTrialPage(flow);
        await flow.find("执行候选结构预检").fire("click");
        const summary = flow.nodes().find((node) => /结构预检未通过/.test(node.textContent));
        assert.ok(summary);
        assert.equal(summary.dataset.tone, "error");
        assert.doesNotMatch(summary.textContent, /FAILED/);
        const items = flow.nodes().filter((node) => node.className === "skill-preflight-item");
        assert.equal(items.length, 2);
        assert.match(items[0].textContent, /search-web · 必需 · 缺少工具映射：请先映射到租户工具（错误编号：err-pf-1）/);
        assert.match(items[1].textContent, /export-doc · 可选 · 可选依赖告警：可选工具未启用/);
    } finally { flow.restore(); }
});

test("试运行未触发目标技能时展示可读中文而非英文枚举原文", async () => {
    const flow = trialPageHarness({startStatuses: ["NOT_TRIGGERED"]});
    try {
        await startWaitingTrial(flow);
        const statusLine = flow.nodes().find((node) => /试运行结果：/.test(node.textContent));
        assert.ok(statusLine);
        assert.match(statusLine.textContent, /运行完成，但未读取目标技能/);
        assert.doesNotMatch(statusLine.textContent, /NOT_TRIGGERED/);
    } finally { flow.restore(); }
});

function v3SkillPageHarness({
    permissions = ["skill:read", "skill:write", "agent:read", "agent:run"],
    capabilities = {
        enabled: true,
        allowedExtensions: [".md", ".txt", ".json"],
        maxZipBytes: 1024,
        maxFiles: 64,
        maxInstructionBytes: 32768,
        maxResourceBytes: 65536,
        codexImport: {available: true, reason: "", sourceLabel: "~/.codex/skills"}
    },
    listHandler,
    detailResponse,
    diffResponse,
    resourceHandler,
    codexListResponse,
    codexImportHandler
} = {}) {
    class V3Node {
        constructor(tag, v3 = false) {
            this.tag = tag;
            this.tagName = tag.toUpperCase();
            this._v3 = v3;
            this.children = [];
            this.dataset = {};
            this.attrs = {};
            this.listeners = {};
            this.value = "";
            this.files = [];
            this.className = "";
            this.textContent = "";
            this.hidden = false;
            this.disabled = false;
            this.open = false;
            this.checked = false;
            this.focused = false;
            this.scrolled = false;
            this.classList = {
                set: new Set(),
                add: (...names) => names.forEach((n) => this.classList.set.add(n)),
                remove: (...names) => names.forEach((n) => this.classList.set.delete(n)),
                toggle: (n, flag) => { if (flag === undefined ? !this.classList.set.has(n) : flag) this.classList.set.add(n); else this.classList.set.delete(n); },
                contains: (n) => this.classList.set.has(n)
            };
        }
        append(...nodes) { this.children.push(...nodes); }
        replaceChildren(...nodes) { this.children = nodes; }
        setAttribute(k, v) { this.attrs[k] = String(v); }
        getAttribute(k) { return this.attrs[k] ?? null; }
        addEventListener(name, cb) { (this.listeners[name] ||= []).push(cb); }
        removeEventListener(name, cb) { if (this.listeners[name]) this.listeners[name] = this.listeners[name].filter((fn) => fn !== cb); }
        showModal() { this.open = true; }
        close() { this.open = false; }
        focus() { this.focused = true; }
        scrollIntoView() { this.scrolled = true; }
        click() { return this.fire("click"); }
        querySelector(selector) { return this.querySelectorAll(selector)[0] || null; }
        querySelectorAll(selector) {
            return this.all().filter((node) => {
                if (selector === "input, button") return ["input", "button"].includes(node.tag);
                if (selector === "button") return node.tag === "button";
                if (selector.startsWith(".")) return node.className.split(" ").includes(selector.slice(1)) || node.classList.contains(selector.slice(1));
                return node.tag === selector;
            });
        }
        all() { return [this, ...this.children.flatMap((n) => (typeof n?.all === "function" ? n.all() : []))]; }
        async fire(name, event = {}) {
            if (this.disabled && name === "click") return;
            const list = [...(this.listeners[name] || [])];
            for (const fn of list) await fn({preventDefault() {}, ...event});
        }
    }
    const ids = new Map([
        ["refreshSkillsBtn", new V3Node("button", true)],
        ["skillPageStatus", new V3Node("p", true)],
        ["skillList", new V3Node("div", true)],
        ["skillDetail", new V3Node("div", true)],
        ["skillUploadForm", new V3Node("form", true)],
        ["skillFile", new V3Node("input", true)],
        ["skillImportBtn", new V3Node("button", true)],
        ["openSkillImportBtn", new V3Node("button", true)],
        ["closeSkillImportBtn", new V3Node("button", true)],
        ["skillImportDialog", new V3Node("dialog", true)],
        ["skillCapabilityHint", new V3Node("p", true)],
        ["importTabZip", new V3Node("button", true)],
        ["importTabCodex", new V3Node("button", true)],
        ["importPanelZip", new V3Node("div", true)],
        ["importPanelCodex", new V3Node("div", true)],
        ["skillZipImportStatus", new V3Node("p", true)],
        ["codexSourceLabel", new V3Node("span", true)],
        ["refreshCodexSkillsBtn", new V3Node("button", true)],
        ["codexSourceStatus", new V3Node("p", true)],
        ["codexSkillList", new V3Node("div", true)],
        ["codexSelectionSummary", new V3Node("p", true)],
        ["codexImportSubmitBtn", new V3Node("button", true)],
        ["codexImportResults", new V3Node("div", true)],
        ["skillSearchInput", new V3Node("input", true)],
        ["skillEnabledFilter", new V3Node("select", true)],
        ["skillListPagination", new V3Node("div", true)],
        ["skillPrevPageBtn", new V3Node("button", true)],
        ["skillNextPageBtn", new V3Node("button", true)],
        ["skillPageSummary", new V3Node("span", true)],
        ["skillConfirmDialog", new V3Node("dialog", true)],
        ["skillConfirmTitle", new V3Node("h2", true)],
        ["skillConfirmMessage", new V3Node("p", true)],
        ["skillConfirmCancelBtn", new V3Node("button", true)],
        ["skillConfirmOkBtn", new V3Node("button", true)]
    ]);
    ids.get("skillUploadForm").append(ids.get("skillFile"), ids.get("skillImportBtn"));
    ids.get("importPanelCodex").hidden = true;
    const document = {
        createElement: (tag) => new V3Node(tag, false),
        getElementById: (id) => ids.get(id) || null
    };
    const oldWindow = global.window;
    global.window = {innerWidth: 1440, sessionStorage: {getItem: () => null, setItem() {}, removeItem() {}}};
    const requests = [];
    const api = {
        request: async (url, options) => {
            requests.push({url, options});
            if (url === "/api/skills/capabilities") return capabilities;
            if (url.startsWith("/api/skills?")) {
                return listHandler ? listHandler(url) : {items: [{id: "s1", name: "demo-skill", description: "示例", versionNo: 2, enabled: true, candidateVersionId: "cand-2", publishedVersionId: "pub-1"}], total: 1, page: 0, size: 50};
            }
            if (url === "/api/skills/s1") {
                return detailResponse || {
                    summary: {id: "s1", name: "demo-skill", description: "示例描述", currentVersionId: "cand-2", candidateVersionId: "cand-2", publishedVersionId: "pub-1", versionNo: 2, enabled: true},
                    content: "# SKILL.md 默认正文",
                    resources: [{path: "a.md", mediaType: "text/markdown", byteLength: 120}, {path: "b.md", mediaType: "text/markdown", byteLength: 240}],
                    boundAgentCount: 3
                };
            }
            if (url.endsWith("/dependencies")) return {revision: 1, items: []};
            if (url.endsWith("/versions")) return [
                {versionId: "cand-2", versionNo: 2, state: "CANDIDATE"},
                {versionId: "pub-1", versionNo: 1, state: "CURRENT_PUBLISHED"}
            ];
            if (url.includes("/versions/diff")) {
                return diffResponse || {
                    instruction: {state: "CHANGED", fromText: "旧正文", toText: "<script>alert(1)</script>新正文"},
                    resources: [{path: "a.md", state: "ADDED", fromText: "", toText: "新增内容"}]
                };
            }
            if (url.includes("/resources?")) return resourceHandler ? resourceHandler(url) : {content: "资源正文"};
            if (url.endsWith("/enabled") && options?.method === "PUT") return {id: "s1", enabled: false};
            if (url === "/api/agents") return [{id: "a1", enabled: true}];
            if (url.includes("/trials/latest")) return {};
            if (url === "/api/skills/codex-source/skills") return codexListResponse || {sourceLabel: "~/.codex/skills", truncated: false, maxListedSkills: 100, items: []};
            if (url === "/api/skills/codex-source/imports" && options?.method === "POST") {
                return codexImportHandler ? codexImportHandler(JSON.parse(options.body)) : {totalCount: 0, createdCount: 0, failedCount: 0, items: []};
            }
            throw new Error(`未配置 V3 测试接口：${url}`);
        }
    };
    const page = skills.createSkillPage({api, document, getSessionEpoch: () => 1, getPermissions: () => permissions});
    const flush = async () => { for (let i = 0; i < 4; i++) await new Promise((r) => setImmediate(r)); };
    return {ids, document, page, requests, flush, restore: () => { global.window = oldWindow; }};
}

test("能力接口展示真实限制并在客户端拦截超限 ZIP 不发上传请求", async () => {
    const flow = v3SkillPageHarness();
    try {
        flow.page.mount(); await flow.flush();
        assert.match(flow.ids.get("skillCapabilityHint").textContent, /ZIP 上限 1\.0 KB/);
        assert.match(flow.ids.get("skillCapabilityHint").textContent, /\.md、\.txt、\.json/);
        flow.ids.get("skillFile").files = [new File(["x".repeat(2048)], "too-big.zip", {type: "application/zip"})];
        await flow.ids.get("skillUploadForm").fire("submit");
        assert.match(flow.ids.get("skillZipImportStatus").textContent, /超过服务端大小上限.*未发起上传/);
        assert.equal(flow.requests.filter((r) => r.options?.method === "POST").length, 0);
    } finally { flow.restore(); }
});

test("Codex 读取面板须确认忽略不受支持文件并按纯文本渲染名称与逐条错误编号", async () => {
    let importedPayload = null;
    const flow = v3SkillPageHarness({
        codexListResponse: {
            sourceLabel: "~/.codex/skills",
            truncated: false,
            maxListedSkills: 100,
            items: [
                {
                    sourceId: "mixed-codex",
                    group: "USER",
                    directoryName: "mixed-codex",
                    name: "<b>mixed-codex</b>",
                    description: "含高影响脚本",
                    status: "NEEDS_CONFIRMATION",
                    alreadyExists: false,
                    includedFileCount: 2,
                    includedBytes: 1200,
                    ignoredFiles: [{path: "scripts/run.ts", byteLength: 800, impact: "HIGH", reason: "脚本不在白名单"}],
                    blockReasons: [],
                    previewDigest: "digest-1"
                },
                {
                    sourceId: ".system/sys-one",
                    group: "SYSTEM",
                    directoryName: "sys-one",
                    name: "sys-one",
                    description: "系统技能",
                    status: "IMPORTABLE",
                    alreadyExists: false,
                    includedFileCount: 1,
                    includedBytes: 500,
                    ignoredFiles: [],
                    blockReasons: [],
                    previewDigest: "digest-2"
                }
            ]
        },
        codexImportHandler: (payload) => {
            importedPayload = payload;
            return {
                totalCount: 1,
                createdCount: 0,
                failedCount: 1,
                items: [{sourceId: "mixed-codex", status: "FAILED", errorCode: "SKILL_CODEX_SOURCE_CHANGED", errorId: "err-codex-9", message: "预览后源技能内容已变化"}]
            };
        }
    });
    try {
        flow.page.mount(); await flow.flush();
        await flow.ids.get("openSkillImportBtn").fire("click");
        assert.equal(flow.ids.get("skillImportDialog").open, true);
        await flow.ids.get("importTabCodex").fire("click");
        await flow.flush();
        const cards = flow.ids.get("codexSkillList").all().filter((n) => n.className === "codex-skill-card");
        assert.equal(cards.length, 2);
        assert.ok(cards[0].all().some((n) => n.textContent === "<b>mixed-codex</b>"));
        // 勾选技能但未勾选确认忽略时，提交按钮必须保持禁用。
        const skillCheck = cards[0].all().find((n) => n.className === "codex-skill-check").all().find((n) => n.tag === "input");
        skillCheck.checked = true;
        await skillCheck.fire("change");
        assert.equal(flow.ids.get("codexImportSubmitBtn").disabled, true);
        const confirmCheck = cards[0].all().find((n) => n.className === "codex-confirm-ignore").all().find((n) => n.tag === "input");
        confirmCheck.checked = true;
        await confirmCheck.fire("change");
        assert.equal(flow.ids.get("codexImportSubmitBtn").disabled, false);
        await flow.ids.get("codexImportSubmitBtn").fire("click");
        await flow.flush();
        assert.deepEqual(importedPayload, {items: [{sourceId: "mixed-codex", previewDigest: "digest-1", confirmIgnoreUnsupported: true}]});
        assert.ok(flow.ids.get("codexImportResults").all().some((n) => /err-codex-9/.test(n.textContent)));
    } finally { flow.restore(); }
});

test("列表搜索、启用筛选与分页向服务端透传 q/enabled/page 参数", async () => {
    const flow = v3SkillPageHarness({
        listHandler: (url) => ({
            items: [{id: "s1", name: "alpha", description: "测试", versionNo: 1, enabled: true}],
            total: 120,
            page: url.includes("page=1") ? 1 : 0,
            size: 50
        })
    });
    try {
        flow.page.mount(); await flow.flush();
        assert.equal(flow.ids.get("skillListPagination").hidden, false);
        assert.match(flow.ids.get("skillPageSummary").textContent, /第 1 \/ 3 页（共 120 项）/);
        flow.ids.get("skillSearchInput").value = "alpha";
        await flow.ids.get("skillSearchInput").fire("keydown", {key: "Enter"});
        await flow.flush();
        flow.ids.get("skillEnabledFilter").value = "true";
        await flow.ids.get("skillEnabledFilter").fire("change");
        await flow.flush();
        await flow.ids.get("skillNextPageBtn").fire("click");
        await flow.flush();
        assert.ok(flow.requests.some((r) => r.url.includes("q=alpha") && r.url.includes("enabled=true") && r.url.includes("page=1")));
    } finally { flow.restore(); }
});

test("资源预览默认展示 SKILL.md、带 aria-pressed 且快速切换防止旧响应覆盖", async () => {
    let resolveSlowA;
    const flow = v3SkillPageHarness({
        resourceHandler: (url) => {
            if (url.includes("path=a.md")) return new Promise((resolve) => { resolveSlowA = () => resolve({content: "慢响应 A"}); });
            return Promise.resolve({content: "快响应 B"});
        }
    });
    try {
        flow.page.mount(); await flow.flush();
        await flow.ids.get("skillList").querySelectorAll("button")[0].fire("click");
        await flow.flush();
        const detail = flow.ids.get("skillDetail");
        assert.ok(detail.all().some((n) => n.textContent === "# SKILL.md 默认正文"));
        const resButtons = detail.all().filter((n) => n.className === "skill-resource-link");
        assert.equal(resButtons[0].getAttribute("aria-pressed"), "true");
        const clickA = resButtons[1].fire("click");
        await resButtons[2].fire("click");
        await flow.flush();
        resolveSlowA();
        await clickA;
        await flow.flush();
        const preview = detail.all().find((n) => n.className === "skill-resource-preview");
        assert.equal(preview.textContent, "快响应 B");
        assert.equal(resButtons[2].getAttribute("aria-pressed"), "true");
        assert.equal(resButtons[1].getAttribute("aria-pressed"), "false");
    } finally { flow.restore(); }
});

test("版本差异按纯文本展示且停用技能弹出绑定影响确认并保留试运行输入", async () => {
    const flow = v3SkillPageHarness();
    try {
        flow.page.mount(); await flow.flush();
        await flow.ids.get("skillList").querySelectorAll("button")[0].fire("click");
        await flow.flush();
        const detail = flow.ids.get("skillDetail");
        assert.ok(detail.all().some((n) => /3 个 Agent 正在绑定/.test(n.textContent)));
        // 查看差异
        const diffBtn = detail.all().find((n) => n.textContent === "查看候选与正式版本差异");
        await diffBtn.fire("click");
        await flow.flush();
        assert.ok(detail.all().some((n) => n.textContent === "<script>alert(1)</script>新正文"));
        // 写入试运行输入
        const textarea = detail.all().find((n) => n.tag === "textarea");
        textarea.value = "请保留这段输入";
        await textarea.fire("input");
        // 点击停用后取消，不得发送 PUT /enabled
        const disableBtn = detail.all().find((n) => n.textContent === "停用技能");
        const cancelFlow = disableBtn.fire("click");
        await flow.flush();
        assert.equal(flow.ids.get("skillConfirmDialog").open, true);
        assert.match(flow.ids.get("skillConfirmMessage").textContent, /3 个 Agent/);
        await flow.ids.get("skillConfirmCancelBtn").fire("click");
        await cancelFlow;
        assert.equal(flow.requests.filter((r) => r.url.endsWith("/enabled")).length, 0);
        // 再次点击并确认，验证发送 PUT 且重绘后保留试运行输入
        const okFlow = disableBtn.fire("click");
        await flow.flush();
        await flow.ids.get("skillConfirmOkBtn").fire("click");
        await okFlow;
        await flow.flush();
        assert.equal(flow.requests.filter((r) => r.url.endsWith("/enabled")).length, 1);
        const restoredTextarea = flow.ids.get("skillDetail").all().find((n) => n.tag === "textarea");
        assert.equal(restoredTextarea.value, "请保留这段输入");
    } finally { flow.restore(); }
});
